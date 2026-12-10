/*
 * Copyright (c) 2022-2023 Snowplow Analytics Ltd. All rights reserved.
 *
 * This program is licensed to you under the Apache License Version 2.0,
 * and you may not use this file except in compliance with the Apache License Version 2.0.
 * You may obtain a copy of the Apache License Version 2.0 at http://www.apache.org/licenses/LICENSE-2.0.
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the Apache License Version 2.0 is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the Apache License Version 2.0 for the specific language governing permissions and limitations there under.
 */
package com.snowplowanalytics.snowplow.enrich.common.enrichments

import org.slf4j.LoggerFactory

import cats.Monad
import cats.data.NonEmptyList

import cats.implicits._

import com.snowplowanalytics.snowplow.badrows.FailureDetails.EnrichmentFailure
import com.snowplowanalytics.snowplow.badrows.{BadRow, FailureDetails, Processor}

import com.snowplowanalytics.snowplow.enrich.common.adapters.RawEvent
import com.snowplowanalytics.snowplow.enrich.common.outputs.EnrichedEvent

/**
 * Atomic fields length validation inspired by
 * https://github.com/snowplow/snowplow-scala-analytics-sdk/blob/master/src/main/scala/com.snowplowanalytics.snowplow.analytics.scalasdk/validate/package.scala
 */
object AtomicFieldsLengthValidator {

  final case class AtomicField(
    name: String,
    enrichedValueExtractor: EnrichedEvent => String,
    enrichedValueSetter: (EnrichedEvent, String) => Unit,
    maxLength: Int
  )

  private val logger = LoggerFactory.getLogger("InvalidEnriched")

  // format: off
  private[enrichments] val atomicFields =
    List(
      AtomicField(name = "app_id",             _.app_id,             _.app_id = _,             maxLength = 255 ),
      AtomicField(name = "platform",           _.platform,           _.platform = _,           maxLength = 255 ),
      AtomicField(name = "event",              _.event,              _.event = _,              maxLength = 128 ),
      AtomicField(name = "event_id",           _.event_id,           _.event_id = _,           maxLength = 36  ),
      AtomicField(name = "name_tracker",       _.name_tracker,       _.name_tracker = _,       maxLength = 128 ),
      AtomicField(name = "v_tracker",          _.v_tracker,          _.v_tracker = _,          maxLength = 100 ),
      AtomicField(name = "v_collector",        _.v_collector,        _.v_collector = _,        maxLength = 100 ),
      AtomicField(name = "v_etl",              _.v_etl,              _.v_etl = _,              maxLength = 100 ),
      AtomicField(name = "user_id",            _.user_id,            _.user_id = _,            maxLength = 255 ),
      AtomicField(name = "user_ipaddress",     _.user_ipaddress,     _.user_ipaddress = _,     maxLength = 128 ),
      AtomicField(name = "user_fingerprint",   _.user_fingerprint,   _.user_fingerprint = _,   maxLength = 128 ),
      AtomicField(name = "domain_userid",      _.domain_userid,      _.domain_userid = _,      maxLength = 128 ),
      AtomicField(name = "network_userid",     _.network_userid,     _.network_userid = _,     maxLength = 128 ),
      AtomicField(name = "geo_country",        _.geo_country,        _.geo_country = _,        maxLength = 2   ),
      AtomicField(name = "geo_region",         _.geo_region,         _.geo_region = _,         maxLength = 3   ),
      AtomicField(name = "geo_city",           _.geo_city,           _.geo_city = _,           maxLength = 75  ),
      AtomicField(name = "geo_zipcode",        _.geo_zipcode,        _.geo_zipcode = _,        maxLength = 15  ),
      AtomicField(name = "geo_region_name",    _.geo_region_name,    _.geo_region_name = _,    maxLength = 100 ),
      AtomicField(name = "ip_isp",             _.ip_isp,             _.ip_isp = _,             maxLength = 100 ),
      AtomicField(name = "ip_organization",    _.ip_organization,    _.ip_organization = _,    maxLength = 128 ),
      AtomicField(name = "ip_domain",          _.ip_domain,          _.ip_domain = _,          maxLength = 128 ),
      AtomicField(name = "ip_netspeed",        _.ip_netspeed,        _.ip_netspeed = _,        maxLength = 100 ),
      AtomicField(name = "page_url",           _.page_url,           _.page_url = _,           maxLength = 4096),
      AtomicField(name = "page_title",         _.page_title,         _.page_title = _,         maxLength = 2000),
      AtomicField(name = "page_referrer",      _.page_referrer,      _.page_referrer = _,      maxLength = 4096),
      AtomicField(name = "page_urlscheme",     _.page_urlscheme,     _.page_urlscheme = _,     maxLength = 16  ),
      AtomicField(name = "page_urlhost",       _.page_urlhost,       _.page_urlhost = _,       maxLength = 255 ),
      AtomicField(name = "page_urlpath",       _.page_urlpath,       _.page_urlpath = _,       maxLength = 3000),
      AtomicField(name = "page_urlquery",      _.page_urlquery,      _.page_urlquery = _,      maxLength = 6000),
      AtomicField(name = "page_urlfragment",   _.page_urlfragment,   _.page_urlfragment = _,   maxLength = 3000),
      AtomicField(name = "refr_urlscheme",     _.refr_urlscheme,     _.refr_urlscheme = _,     maxLength = 16  ),
      AtomicField(name = "refr_urlhost",       _.refr_urlhost,       _.refr_urlhost = _,       maxLength = 255 ),
      AtomicField(name = "refr_urlpath",       _.refr_urlpath,       _.refr_urlpath = _,       maxLength = 6000),
      AtomicField(name = "refr_urlquery",      _.refr_urlquery,      _.refr_urlquery = _,      maxLength = 6000),
      AtomicField(name = "refr_urlfragment",   _.refr_urlfragment,   _.refr_urlfragment = _,   maxLength = 3000),
      AtomicField(name = "refr_medium",        _.refr_medium,        _.refr_medium = _,        maxLength = 25  ),
      AtomicField(name = "refr_source",        _.refr_source,        _.refr_source = _,        maxLength = 50  ),
      AtomicField(name = "refr_term",          _.refr_term,          _.refr_term = _,          maxLength = 255 ),
      AtomicField(name = "mkt_medium",         _.mkt_medium,         _.mkt_medium = _,         maxLength = 255 ),
      AtomicField(name = "mkt_source",         _.mkt_source,         _.mkt_source = _,         maxLength = 255 ),
      AtomicField(name = "mkt_term",           _.mkt_term,           _.mkt_term = _,           maxLength = 255 ),
      AtomicField(name = "mkt_content",        _.mkt_content,        _.mkt_content = _,        maxLength = 500 ),
      AtomicField(name = "mkt_campaign",       _.mkt_campaign,       _.mkt_campaign = _,       maxLength = 255 ),
      AtomicField(name = "se_category",        _.se_category,        _.se_category = _,        maxLength = 1000),
      AtomicField(name = "se_action",          _.se_action,          _.se_action = _,          maxLength = 1000),
      AtomicField(name = "se_label",           _.se_label,           _.se_label = _,           maxLength = 4096),
      AtomicField(name = "se_property",        _.se_property,        _.se_property = _,        maxLength = 1000),
      AtomicField(name = "tr_orderid",         _.tr_orderid,         _.tr_orderid = _,         maxLength = 255 ),
      AtomicField(name = "tr_affiliation",     _.tr_affiliation,     _.tr_affiliation = _,     maxLength = 255 ),
      AtomicField(name = "tr_city",            _.tr_city,            _.tr_city = _,            maxLength = 255 ),
      AtomicField(name = "tr_state",           _.tr_state,           _.tr_state = _,           maxLength = 255 ),
      AtomicField(name = "tr_country",         _.tr_country,         _.tr_country = _,         maxLength = 255 ),
      AtomicField(name = "ti_orderid",         _.ti_orderid,         _.ti_orderid = _,         maxLength = 255 ),
      AtomicField(name = "ti_sku",             _.ti_sku,             _.ti_sku = _,             maxLength = 255 ),
      AtomicField(name = "ti_name",            _.ti_name,            _.ti_name = _,            maxLength = 255 ),
      AtomicField(name = "ti_category",        _.ti_category,        _.ti_category = _,        maxLength = 255 ),
      AtomicField(name = "useragent",          _.useragent,          _.useragent = _,          maxLength = 1000),
      AtomicField(name = "br_name",            _.br_name,            _.br_name = _,            maxLength = 50  ),
      AtomicField(name = "br_family",          _.br_family,          _.br_family = _,          maxLength = 50  ),
      AtomicField(name = "br_version",         _.br_version,         _.br_version = _,         maxLength = 50  ),
      AtomicField(name = "br_type",            _.br_type,            _.br_type = _,            maxLength = 50  ),
      AtomicField(name = "br_renderengine",    _.br_renderengine,    _.br_renderengine = _,    maxLength = 50  ),
      AtomicField(name = "br_lang",            _.br_lang,            _.br_lang = _,            maxLength = 255 ),
      AtomicField(name = "br_colordepth",      _.br_colordepth,      _.br_colordepth = _,      maxLength = 12  ),
      AtomicField(name = "os_name",            _.os_name,            _.os_name = _,            maxLength = 50  ),
      AtomicField(name = "os_family",          _.os_family,          _.os_family = _,          maxLength = 50  ),
      AtomicField(name = "os_manufacturer",    _.os_manufacturer,    _.os_manufacturer = _,    maxLength = 50  ),
      AtomicField(name = "os_timezone",        _.os_timezone,        _.os_timezone = _,        maxLength = 255 ),
      AtomicField(name = "dvce_type",          _.dvce_type,          _.dvce_type = _,          maxLength = 50  ),
      AtomicField(name = "doc_charset",        _.doc_charset,        _.doc_charset = _,        maxLength = 128 ),
      AtomicField(name = "tr_currency",        _.tr_currency,        _.tr_currency = _,        maxLength = 3   ),
      AtomicField(name = "ti_currency",        _.ti_currency,        _.ti_currency = _,        maxLength = 3   ),
      AtomicField(name = "base_currency",      _.base_currency,      _.base_currency = _,      maxLength = 3   ),
      AtomicField(name = "geo_timezone",       _.geo_timezone,       _.geo_timezone = _,       maxLength = 64  ),
      AtomicField(name = "mkt_clickid",        _.mkt_clickid,        _.mkt_clickid = _,        maxLength = 128 ),
      AtomicField(name = "mkt_network",        _.mkt_network,        _.mkt_network = _,        maxLength = 64  ),
      AtomicField(name = "etl_tags",           _.etl_tags,           _.etl_tags = _,           maxLength = 500 ),
      AtomicField(name = "refr_domain_userid", _.refr_domain_userid, _.refr_domain_userid = _, maxLength = 128 ),
      AtomicField(name = "domain_sessionid",   _.domain_sessionid,   _.domain_sessionid = _,   maxLength = 128 ),
      AtomicField(name = "event_vendor",       _.event_vendor,       _.event_vendor = _,       maxLength = 1000),
      AtomicField(name = "event_name",         _.event_name,         _.event_name = _,         maxLength = 1000),
      AtomicField(name = "event_format",       _.event_format,       _.event_format = _,       maxLength = 128 ),
      AtomicField(name = "event_version",      _.event_version,      _.event_version = _,      maxLength = 128 ),
      AtomicField(name = "event_fingerprint",  _.event_fingerprint,  _.event_fingerprint = _,  maxLength = 128 )
    )
  // format: on

  def validate[F[_]: Monad](
    event: EnrichedEvent,
    rawEvent: RawEvent,
    processor: Processor,
    acceptInvalid: Boolean,
    truncateInvalid: Boolean,
    invalidCount: F[Unit]
  ): F[Either[BadRow, Unit]] =
    atomicFields.filter(isTooLong(event)) match {
      case Nil =>
        Monad[F].pure(Right(()))
      case head :: tail =>
        val invalidFields = NonEmptyList(head, tail)
        val errors = invalidFields.map(errorMessage)
        if (truncateInvalid)
          Monad[F].pure(invalidFields.toList.foreach(truncateField(event))) *>
            handleTruncatedFields(invalidCount, event, invalidFields.map(_.name)) *>
            Monad[F].pure(Right(()))
        else if (acceptInvalid)
          handleAcceptableBadRow(invalidCount, event, errors) *> Monad[F].pure(Right(()))
        else
          Monad[F].pure(buildBadRow(event, rawEvent, processor, errors).asLeft)
    }

  private def isTooLong(event: EnrichedEvent)(atomicField: AtomicField): Boolean = {
    val actualValue = atomicField.enrichedValueExtractor(event)
    actualValue != null && actualValue.length > atomicField.maxLength
  }

  private def errorMessage(atomicField: AtomicField): String =
    s"Field ${atomicField.name} longer than maximum allowed size ${atomicField.maxLength}"

  private def truncateField(event: EnrichedEvent)(atomicField: AtomicField): Unit =
    atomicField.enrichedValueSetter(event, truncate(atomicField.enrichedValueExtractor(event), atomicField.maxLength))

  private[enrichments] def truncate(value: String, maxLength: Int): String =
    if (value.length <= maxLength) value
    else if (maxLength > 0 && Character.isHighSurrogate(value.charAt(maxLength - 1))) value.substring(0, maxLength - 1)
    else value.substring(0, maxLength)

  private def buildBadRow(
    event: EnrichedEvent,
    rawEvent: RawEvent,
    processor: Processor,
    errors: NonEmptyList[String]
  ): BadRow.EnrichmentFailures =
    EnrichmentManager.buildEnrichmentFailuresBadRow(
      NonEmptyList(
        asEnrichmentFailure("Enriched event does not conform to atomic schema field's length restrictions"),
        errors.toList.map(asEnrichmentFailure)
      ),
      EnrichedEvent.toPartiallyEnrichedEvent(event),
      RawEvent.toRawEvent(rawEvent),
      processor
    )

  private def handleAcceptableBadRow[F[_]: Monad](
    invalidCount: F[Unit],
    event: EnrichedEvent,
    errors: NonEmptyList[String]
  ): F[Unit] =
    invalidCount *>
      Monad[F].pure(
        logger.debug(
          s"Enriched event not valid against atomic schema. Event id: ${event.event_id}. Invalid fields: ${errors.toList.mkString(",")}"
        )
      )

  private def handleTruncatedFields[F[_]: Monad](
    invalidCount: F[Unit],
    event: EnrichedEvent,
    truncatedFields: NonEmptyList[String]
  ): F[Unit] = {
    val fields = truncatedFields.toList.mkString(",")
    invalidCount *>
      Monad[F].pure(
        logger.debug(s"Enriched event truncated to atomic schema field lengths. Event id: ${event.event_id}. Truncated fields: $fields")
      )
  }

  private def asEnrichmentFailure(errorMessage: String): EnrichmentFailure =
    EnrichmentFailure(
      enrichment = None,
      FailureDetails.EnrichmentFailureMessage.Simple(errorMessage)
    )
}
