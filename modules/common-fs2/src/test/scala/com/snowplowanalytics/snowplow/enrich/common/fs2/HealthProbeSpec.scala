package com.snowplowanalytics.snowplow.enrich.common.fs2

import scala.concurrent.duration._

import cats.implicits._

import cats.effect.{Deferred, IO}
import cats.effect.testing.specs2.CatsEffect

import fs2.Stream

import org.http4s.{Method, Request, Status, Uri}

import org.specs2.mutable.Specification

import com.snowplowanalytics.snowplow.enrich.common.fs2.HealthProbe.{Liveness, State, Tracker}
import com.snowplowanalytics.snowplow.enrich.common.fs2.config.io.{HealthProbe => HealthProbeConfig}
import com.snowplowanalytics.snowplow.enrich.common.fs2.io.Clients
import com.snowplowanalytics.snowplow.enrich.common.fs2.test.TestEnvironment

class HealthProbeSpec extends Specification with CatsEffect {

  sequential

  override val Timeout = 1.minute

  private def get(path: String): Request[IO] =
    Request[IO](Method.GET, Uri.unsafeFromString(path))

  private def statusOf(
    tracker: Tracker[IO],
    unhealthyAfter: FiniteDuration,
    path: String
  ): IO[Status] =
    HealthProbe.httpApp[IO](tracker, unhealthyAfter).run(get(path)).map(_.status)

  "liveness" should {
    "be healthy when nothing is in flight, however long ago the last progress was" in {
      HealthProbe.liveness(State(true, 0L, 0.seconds), 1.hour, 5.minutes) must beEqualTo(Liveness.Healthy)
    }

    "be healthy when chunks are in flight and progress was recent" in {
      HealthProbe.liveness(State(true, 3L, 10.minutes), 14.minutes, 5.minutes) must beEqualTo(Liveness.Healthy)
    }

    "be stuck when chunks are in flight and there has been no progress for unhealthyAfter" in {
      HealthProbe.liveness(State(true, 2L, 10.minutes), 15.minutes, 5.minutes) must beEqualTo(Liveness.Stuck(2L, 5.minutes))
    }
  }

  "Tracker" should {
    "report not ready until setReady is called" in {
      for {
        tracker <- Tracker.make[IO]
        before <- statusOf(tracker, 1.minute, "/health/ready")
        _ <- tracker.setReady
        after <- statusOf(tracker, 1.minute, "/health/ready")
      } yield (before must beEqualTo(Status.ServiceUnavailable)) and (after must beEqualTo(Status.Ok))
    }

    "stay live while idle past unhealthyAfter" in {
      for {
        tracker <- Tracker.make[IO]
        _ <- tracker.setReady
        _ <- tracker.chunkTaken
        _ <- tracker.chunkCheckpointed
        _ <- IO.sleep(300.millis)
        status <- statusOf(tracker, 100.millis, "/health/live")
      } yield status must beEqualTo(Status.Ok)
    }

    "fail liveness when a chunk is taken and not checkpointed within unhealthyAfter" in {
      for {
        tracker <- Tracker.make[IO]
        _ <- tracker.chunkTaken
        _ <- tracker.chunkTaken
        _ <- tracker.chunkCheckpointed
        early <- statusOf(tracker, 200.millis, "/health/live")
        _ <- IO.sleep(300.millis)
        late <- statusOf(tracker, 200.millis, "/health/live")
        _ <- tracker.chunkCheckpointed
        recovered <- statusOf(tracker, 200.millis, "/health/live")
      } yield (early must beEqualTo(Status.Ok)) and
        (late must beEqualTo(Status.ServiceUnavailable)) and
        (recovered must beEqualTo(Status.Ok))
    }

    "return 404 for other paths" in {
      Tracker.make[IO].flatMap(statusOf(_, 1.minute, "/health")).map(_ must beEqualTo(Status.NotFound))
    }
  }

  "Enrich.run with a health probe" should {
    "become ready on start and stay live once all chunks are checkpointed" in {
      val source = Stream.emit(Array[Byte](1, 2, 3)) ++ Stream.emit(Array[Byte](4, 5, 6))
      TestEnvironment.make(source).use { test =>
        for {
          tracker <- Tracker.make[IO]
          before <- tracker.isReady
          _ <- Enrich.run[IO, Array[Byte]](test.env, tracker).compile.drain
          after <- tracker.isReady
          _ <- IO.sleep(300.millis)
          liveness <- tracker.liveness(100.millis)
        } yield (before must beFalse) and (after must beTrue) and (liveness must beEqualTo(Liveness.Healthy))
      }
    }

    "fail liveness when checkpointing does not complete within unhealthyAfter" in {
      val source = Stream.emit(Array[Byte](1, 2, 3))
      TestEnvironment.make(source).use { test =>
        for {
          tracker <- Tracker.make[IO]
          gate <- Deferred[IO, Unit]
          env = test.env.copy(checkpoint = (_: List[Array[Byte]]) => gate.get)
          result <- Enrich.run[IO, Array[Byte]](env, tracker).compile.drain.background.use { _ =>
                      for {
                        _ <- IO.sleep(1.second)
                        ready <- tracker.isReady
                        liveness <- tracker.liveness(500.millis)
                        _ <- gate.complete(())
                      } yield (ready must beTrue) and (liveness must beLike { case Liveness.Stuck(1L, _) => ok })
                    }
        } yield result
      }
    }
  }

  "HealthProbe.resource" should {
    val port = 18765
    val ready = s"http://localhost:$port/health/ready"
    val live = s"http://localhost:$port/health/live"

    "serve the probe endpoints over HTTP when enabled" in {
      val config = HealthProbeConfig(enabled = true, port = port, unhealthyAfter = 1.minute)
      (Clients.mkHttp[IO](), HealthProbe.resource[IO](config)).tupled.use { case (client, probe) =>
        for {
          before <- client.status(get(ready))
          _ <- probe.setReady
          after <- client.status(get(ready))
          liveness <- client.status(get(live))
        } yield (before must beEqualTo(Status.ServiceUnavailable)) and
          (after must beEqualTo(Status.Ok)) and
          (liveness must beEqualTo(Status.Ok))
      }
    }

    "not start a server when disabled" in {
      val config = HealthProbeConfig(enabled = false, port = port, unhealthyAfter = 1.minute)
      (Clients.mkHttp[IO](), HealthProbe.resource[IO](config)).tupled.use { case (client, _) =>
        client.status(get(ready)).attempt.map(_ must beLeft)
      }
    }
  }
}
