package com.snowplowanalytics.snowplow.enrich.common.fs2

import scala.concurrent.duration.FiniteDuration

import cats.Applicative
import cats.implicits._

import cats.effect.kernel.{Async, Ref, Resource, Sync}

import com.comcast.ip4s.{Host, Port}

import fs2.io.net.Network

import org.http4s.{HttpApp, Method, Response, Status}
import org.http4s.ember.server.EmberServerBuilder

import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.slf4j.Slf4jLogger

import com.snowplowanalytics.snowplow.enrich.common.fs2.config.io.{HealthProbe => HealthProbeConfig}

/**
 * Tracks whether the enrich stream is ready and still making progress.
 *
 * A chunk is in flight from the moment it is taken from the source until it is checkpointed.
 * The stream is considered stuck when at least one chunk is in flight and no chunk has been
 * checkpointed for longer than `unhealthyAfter`. When nothing is in flight the stream is idle,
 * which is healthy.
 */
trait HealthProbe[F[_]] {

  /** The assets are loaded and the enrich stream has started */
  def setReady: F[Unit]

  /** A chunk has been taken from the source */
  def chunkTaken: F[Unit]

  /** A chunk has been sunk and checkpointed */
  def chunkCheckpointed: F[Unit]
}

object HealthProbe {

  private implicit def unsafeLogger[F[_]: Sync]: Logger[F] =
    Slf4jLogger.getLogger[F]

  final case class State(
    ready: Boolean,
    inFlight: Long,
    lastProgress: FiniteDuration
  )

  sealed trait Liveness
  object Liveness {
    case object Healthy extends Liveness
    final case class Stuck(inFlight: Long, since: FiniteDuration) extends Liveness
  }

  def liveness(
    state: State,
    now: FiniteDuration,
    unhealthyAfter: FiniteDuration
  ): Liveness = {
    val stalledFor = now - state.lastProgress
    if (state.inFlight > 0L && stalledFor >= unhealthyAfter) Liveness.Stuck(state.inFlight, stalledFor)
    else Liveness.Healthy
  }

  def noop[F[_]: Applicative]: HealthProbe[F] =
    new HealthProbe[F] {
      def setReady: F[Unit] = Applicative[F].unit
      def chunkTaken: F[Unit] = Applicative[F].unit
      def chunkCheckpointed: F[Unit] = Applicative[F].unit
    }

  /** Starts the HTTP server if the probe is enabled, otherwise returns a no-op probe */
  def resource[F[_]: Async](config: HealthProbeConfig): Resource[F, HealthProbe[F]] =
    if (config.enabled)
      for {
        tracker <- Resource.eval(Tracker.make[F])
        _ <- server[F](config, tracker)
      } yield tracker
    else
      Resource.pure[F, HealthProbe[F]](noop[F])

  final class Tracker[F[_]: Sync] private (state: Ref[F, State]) extends HealthProbe[F] {

    def setReady: F[Unit] =
      state.update(_.copy(ready = true))

    def chunkTaken: F[Unit] =
      Sync[F].monotonic.flatMap { now =>
        state.update { s =>
          if (s.inFlight === 0L) s.copy(inFlight = 1L, lastProgress = now)
          else s.copy(inFlight = s.inFlight + 1L)
        }
      }

    def chunkCheckpointed: F[Unit] =
      Sync[F].monotonic.flatMap { now =>
        state.update(s => s.copy(inFlight = math.max(0L, s.inFlight - 1L), lastProgress = now))
      }

    def isReady: F[Boolean] =
      state.get.map(_.ready)

    def liveness(unhealthyAfter: FiniteDuration): F[Liveness] =
      for {
        now <- Sync[F].monotonic
        s <- state.get
      } yield HealthProbe.liveness(s, now, unhealthyAfter)
  }

  object Tracker {
    def make[F[_]: Sync]: F[Tracker[F]] =
      Sync[F].monotonic.flatMap { now =>
        Ref.of[F, State](State(ready = false, inFlight = 0L, lastProgress = now)).map(new Tracker[F](_))
      }
  }

  def httpApp[F[_]: Sync](tracker: Tracker[F], unhealthyAfter: FiniteDuration): HttpApp[F] =
    HttpApp[F] { req =>
      (req.method, req.uri.path.renderString) match {
        case (Method.GET, "/health/live") =>
          tracker.liveness(unhealthyAfter).flatMap {
            case Liveness.Healthy =>
              Response[F](Status.Ok).withEntity("OK").pure[F]
            case Liveness.Stuck(inFlight, stalledFor) =>
              val msg = s"$inFlight chunk(s) in flight and nothing checkpointed for ${stalledFor.toSeconds} seconds"
              Logger[F].warn(s"Liveness probe failed: $msg").as(Response[F](Status.ServiceUnavailable).withEntity(msg))
          }
        case (Method.GET, "/health/ready") =>
          tracker.isReady.map {
            case true => Response[F](Status.Ok).withEntity("OK")
            case false => Response[F](Status.ServiceUnavailable).withEntity("Not ready")
          }
        case _ =>
          Response[F](Status.NotFound).pure[F]
      }
    }

  private def server[F[_]: Async](config: HealthProbeConfig, tracker: Tracker[F]): Resource[F, Unit] = {
    implicit val network: Network[F] = Network.forAsync[F]
    for {
      port <- Resource.eval(
                Port
                  .fromInt(config.port)
                  .liftTo[F](new IllegalArgumentException(s"Invalid health probe port ${config.port}"))
              )
      _ <- EmberServerBuilder
             .default[F]
             .withHost(Host.fromString("0.0.0.0").get)
             .withPort(port)
             .withHttpApp(httpApp[F](tracker, config.unhealthyAfter))
             .build
      _ <- Resource.eval(Logger[F].info(s"Health probe listening on port ${config.port}"))
    } yield ()
  }
}
