package com.snowplowanalytics.snowplow.enrich.common.enrichments

import java.nio.charset.StandardCharsets.UTF_8

import cats.effect.{IO, Ref}
import cats.effect.testing.specs2.CatsEffect

import org.specs2.mutable.Specification

import com.snowplowanalytics.snowplow.badrows.{BadRow, Processor}

import com.snowplowanalytics.snowplow.enrich.common.adapters.RawEvent
import com.snowplowanalytics.snowplow.enrich.common.loaders.CollectorPayload
import com.snowplowanalytics.snowplow.enrich.common.outputs.EnrichedEvent

class AtomicFieldsLengthValidatorSpec extends Specification with CatsEffect {
  import AtomicFieldsLengthValidator.{atomicFields, truncate}
  import AtomicFieldsLengthValidatorSpec._

  "validate" should {
    "leave a valid event unchanged with truncation enabled" >> {
      val event = validEvent()
      val before = fieldValues(event)
      for {
        counter <- Ref.of[IO, Int](0)
        result <- run(event, acceptInvalid = false, truncateInvalid = true, counter)
        count <- counter.get
      } yield (result must beRight) and (fieldValues(event) must beEqualTo(before)) and (count must beEqualTo(0))
    }

    "truncate every over-length atomic field to its maximum length" >> {
      val event = new EnrichedEvent()
      atomicFields.foreach(f => f.enrichedValueSetter(event, "x" * (f.maxLength + 10)))
      for {
        counter <- Ref.of[IO, Int](0)
        result <- run(event, acceptInvalid = false, truncateInvalid = true, counter)
        count <- counter.get
        revalidated <- run(event, acceptInvalid = false, truncateInvalid = false, counter)
      } yield (result must beRight) and
        (count must beEqualTo(1)) and
        (revalidated must beRight) and
        atomicFields.map(f => f.enrichedValueExtractor(event) aka f.name must beEqualTo("x" * f.maxLength)).reduce(_ and _)
    }

    "truncate only the over-length fields" >> {
      val event = validEvent()
      event.page_url = "https://example.com/?q=" + "a" * 5000
      event.se_property = "p" * 1500
      for {
        counter <- Ref.of[IO, Int](0)
        result <- run(event, acceptInvalid = false, truncateInvalid = true, counter)
      } yield (result must beRight) and
        (event.page_url must beEqualTo(("https://example.com/?q=" + "a" * 5000).take(4096))) and
        (event.se_property must beEqualTo("p" * 1000)) and
        (event.app_id must beEqualTo("app")) and
        (event.page_title must beEqualTo("title")) and
        (event.user_id must beNull)
    }

    "truncate when acceptInvalid is also enabled" >> {
      val event = validEvent()
      event.page_url = "u" * 5000
      for {
        counter <- Ref.of[IO, Int](0)
        result <- run(event, acceptInvalid = true, truncateInvalid = true, counter)
      } yield (result must beRight) and (event.page_url.length must beEqualTo(4096))
    }

    "emit a bad row and leave the event unchanged when both flags are disabled" >> {
      val event = validEvent()
      event.page_url = "u" * 5000
      for {
        counter <- Ref.of[IO, Int](0)
        result <- run(event, acceptInvalid = false, truncateInvalid = false, counter)
        count <- counter.get
      } yield (result must beLeft.like { case _: BadRow.EnrichmentFailures => ok }) and
        (event.page_url.length must beEqualTo(5000)) and
        (count must beEqualTo(0))
    }

    "accept the event without changing it when only acceptInvalid is enabled" >> {
      val event = validEvent()
      event.page_url = "u" * 5000
      for {
        counter <- Ref.of[IO, Int](0)
        result <- run(event, acceptInvalid = true, truncateInvalid = false, counter)
        count <- counter.get
      } yield (result must beRight) and (event.page_url.length must beEqualTo(5000)) and (count must beEqualTo(1))
    }
  }

  "truncate" should {
    "count characters, not bytes" >> {
      val result = truncate("é" * 20, 10)
      (result must beEqualTo("é" * 10)) and (result.getBytes(UTF_8).length must beEqualTo(20))
    }

    "not split a surrogate pair at the boundary" >> {
      val value = "a" * 9 + "😀" + "b"
      val result = truncate(value, 10)
      (result must beEqualTo("a" * 9)) and (new String(result.getBytes(UTF_8), UTF_8) must beEqualTo(result))
    }

    "keep a surrogate pair that ends at the boundary" >> {
      val value = "a" * 8 + "😀" + "b"
      truncate(value, 10) must beEqualTo("a" * 8 + "😀")
    }

    "leave a value within the limit unchanged" >> {
      truncate("abc", 3) must beEqualTo("abc")
    }
  }
}

object AtomicFieldsLengthValidatorSpec {
  private val processor = Processor("ssc-tests", "0.0.0")

  private val rawEvent = RawEvent(
    CollectorPayload.Api("com.snowplowanalytics.snowplow", "tp2"),
    Map.empty,
    None,
    CollectorPayload.Source("clj-tomcat", "UTF-8", None),
    CollectorPayload.Context(None, None, None, None, Nil, None)
  )

  def validEvent(): EnrichedEvent = {
    val event = new EnrichedEvent()
    event.app_id = "app"
    event.platform = "web"
    event.event = "page_view"
    event.event_id = "8f4c1a43-ef5a-4b84-a6dc-2e4d6a5f4d0b"
    event.page_url = "https://example.com/path?q=1"
    event.page_title = "title"
    event
  }

  def fieldValues(event: EnrichedEvent): List[String] =
    AtomicFieldsLengthValidator.atomicFields.map(_.enrichedValueExtractor(event))

  def run(
    event: EnrichedEvent,
    acceptInvalid: Boolean,
    truncateInvalid: Boolean,
    counter: Ref[IO, Int]
  ): IO[Either[BadRow, Unit]] =
    AtomicFieldsLengthValidator.validate[IO](event, rawEvent, processor, acceptInvalid, truncateInvalid, counter.update(_ + 1))
}
