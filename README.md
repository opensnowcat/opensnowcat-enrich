# OpenSnowcat Enrich
![GitHub Release](https://img.shields.io/github/v/release/opensnowcat/opensnowcat-enrich?link=https%3A%2F%2Fgithub.com%2Fopensnowcat%2Fopensnowcat-collector%2Freleases)
[![main](https://github.com/opensnowcat/opensnowcat-enrich/actions/workflows/test.yml/badge.svg?branch=main)](https://github.com/opensnowcat/opensnowcat-enrich/actions/workflows/test.yml)
[![License][license-image]][license]

## Welcome

The OpenSnowcat Enrich is an open-source fork of Snowplow Enrich following the license changes in 2023 and early 2024. We're looking to sustain an analytics platform for the many businesses dependent on the rights granted by the original Apache v2.0 License.

OpenSnowcat Enrich provides record-level enrichment only: feeding in 1 raw Snowplow event will yield exactly 1 record out, where a record may be an enriched Snowplow event or a reported bad record.

## Over-length atomic fields

Enrich validates every enriched event against the maximum lengths of the atomic schema's string fields (for example `page_url` is limited to 4096 characters and `se_property` to 1000). Two feature flags control what happens when a field is too long:

| `acceptInvalid` | `truncateInvalidFields` | Result |
|---|---|---|
| `false` | `false` | The event is emitted as a bad row (default). |
| `true` | `false` | The event is emitted unchanged, with the over-length values. |
| any | `true` | Each over-length field is truncated to its maximum length and the event is emitted. |

Truncation counts characters the same way the validator does (UTF-16 code units, as `String.length` in the JVM), and never splits a surrogate pair, so the result is valid UTF-8. Each event that has one or more fields truncated increments the `invalid_enriched` metric, and the `InvalidEnriched` logger writes the event id and the names of the truncated fields at debug level.

```hocon
"featureFlags": {
  "truncateInvalidFields": true
}
```

## Project Resources
 - [Project Website](https://opensnowcat.io/)

## Security

If you discover a potential security issue in this project we ask that you notify OpenSnowcat Security directly via email to security@opensnowcat.io. Please do not create a public GitHub issue.


## License

This project is licensed under the [Apache License, Version 2.0][license] (the "License"); you may not use this software except in compliance with the License.

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

## Copyright
Copyright OpenSnowcat Contributors. See [NOTICE](NOTICE.txt) for details.


## Trademark

OpenSnowcat includes certain Apache-licensed Snowplow code from Snowplow Ltd. and other source code. Snowplow Ltd. is not the source of that other source code. SNOWPLOW is a registered trademark of Snowplow Ltd.

[license-image]: http://img.shields.io/badge/license-Apache--2-blue.svg?style=flat
[license]: http://www.apache.org/licenses/LICENSE-2.0
