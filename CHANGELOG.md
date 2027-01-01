# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.8.0] - 2027-01-01

### Added

- **`getRegion()` on the auth check response** - the data region of the team's account, `"eu"` or `"us"`. `null` when the API does not send it.

## [1.7.0] - 2026-09-22

### Fixed

- **A legacy read returned a `null` state.** Reading back an old numeric
  provider transmission id is answered from delivery events, which report the
  *provider's* vocabulary — a delivered email comes back `delivered`, which is
  none of the five Lettr states. Gson deserializes an unrecognised enum value
  to `null`, so `getState()` broke its own `@Nonnull` contract and handed the
  caller an NPE waiting to happen. `ScheduledEmailState` now carries
  `SUBMITTED`, `GENERATING`, `DELIVERED` and `BOUNCED` — deprecated, because
  only that path can produce them — and anything it still does not recognise
  reads as `UNKNOWN` rather than null, so a state the API adds later cannot
  break reads again.

Scheduled emails were reworked server-side and this release follows that rework. Lettr used to hand a scheduled email straight to SparkPost, which made the provider's transmission the object you addressed; SparkPost retired per-transmission GET and DELETE, so Lettr now **owns the schedule** and only hands the email over when it is due. That moves the identity of a scheduled email, and this is the release where the client stops pretending otherwise.

### Changed

- **`ScheduledEmail.getState()` now returns `ScheduledEmailState`, not `String` — this will not compile against existing code.** Anything doing `"scheduled".equals(email.getState())` or `switch (email.getState())` over strings has to change to `email.getState() == ScheduledEmailState.SCHEDULED`. It is the one breaking change here, and it is deliberate: the old Javadoc listed the *provider's* states (`submitted`, `generating`, `delivered`, `bounced`, `unknown`), none of which a scheduled email reports any more. A string comparison against those values compiles perfectly and is silently always false — worse than a compile error, because it fails at the point where you decide whether an email still goes out. The five states are `SCHEDULED`, `SENDING`, `SENT`, `CANCELLED`, `FAILED`.

  `ScheduledEmailState` carries `isCancellable()` (only `SCHEDULED` — from `SENDING` on, the provider has it and will not recall it) and `isTerminal()` (`SENT`, `CANCELLED`, `FAILED`, i.e. polling will never report anything new). `isCancellable()` is a local pre-check on a state you read at some earlier moment, not a guarantee: a cancel can still lose the race.
- **`emails().schedule()` returns `ScheduledEmail`, not `CreateEmailResponse`.** The API now answers the create with the whole scheduled email, so the `sch_` id, the state and the scheduled time come back in one call instead of costing a follow-up GET. `CreateEmailResponse`'s three fields are all still there under the same names, so `getRequestId()` / `getAccepted()` / `getRejected()` keep working; only a declared `CreateEmailResponse` variable type needs updating.
- **`emails().cancelScheduled()` returns the cancelled `ScheduledEmail` instead of `void`.** The endpoint changed from 204-no-content to 200 with a body, and the body is worth having: it is in state `CANCELLED` with `accepted` back to 0, which is the confirmation that nothing will be delivered. Existing calls that ignore the return value keep compiling.
- **`getScheduled()` and `cancelScheduled()` take `requestId`, not `transmissionId`.** A rename only — the parameter position and type are unchanged — but the *value* you pass is different, and that is the part to read twice. See below.

### Added

- **`ScheduledEmail.getRequestId()`** — Lettr's own id, prefixed `sch_`, and the id that addresses a scheduled email. This is what `schedule()` hands you and what `getScheduled()` / `cancelScheduled()` expect.
- **`ScheduledEmail.getTransmissionId()` is now `@Nullable`**, because it always could be and the annotation was a lie. It is the *provider's* id, it stays `null` until the email is actually sent, and it is the value that appears on **webhook events** — so it is what you correlate webhooks against, and `requestId` is not. Reading it while an email is still scheduled gets you `null`, by design, not by omission.

  Passing an old numeric SparkPost transmission id to `getScheduled()` still works: the API answers it from delivery events, in a payload that carries no `request_id` at all. The SDK fills `requestId` in from the id you asked about, so `getRequestId()` is always the id that addresses the email you are holding, whichever era it came from.
- **`emails().listScheduled()`** and `listScheduled(ListScheduledEmailsParams)` — `GET /emails/scheduled`, which did not exist before. Offset-paginated (`ListScheduledEmailsResponse.getPagination()` is the shared `OffsetPagination`, *not* the cursor pagination `emails().list()` uses), filterable by `status(ScheduledEmailState)`, `perPage` 1–100 defaulting to 25, `page` 1-based. This is the only way to find a scheduled email whose `sch_` id you did not keep.
- **`ScheduledEmail.getAccepted()`, `getRejected()`, `getTag()`, `getFailureReason()`** — all four were already in the payload and silently dropped. `getFailureReason()` is populated only in the `FAILED` state; `getAccepted()` drops to 0 on cancel.

### Fixed

- `ScheduledEmail.getRecipients()` and `getEvents()` were annotated `@Nonnull` but returned the raw deserialized field, so they returned `null` whenever the API omitted the key — an NPE in the exact shape the annotation promised was impossible. Both now fall back to an empty list, matching `ListCampaignsResponse.getCampaigns()`.
- `ScheduledEmail.getSubject()` is `@Nullable`. The API returns `null` for a template-only send; the getter claimed otherwise.
- The scheduling window in `ScheduleEmailOptions`'s Javadoc said "within 3 days". It is **5 minutes to 30 days**; it has been 30 days since the rework, and the documented limit would have had callers rejecting valid sends client-side.
- `ScheduleEmailOptions`'s `scheduled_at` was the only model field in the SDK relying on its literal Java name to reach the wire instead of `@SerializedName`. It now carries the annotation (and the field is named `scheduledAt`), so an obfuscated or shrunk build cannot silently drop the schedule and send the email immediately.

### Notes

- `HttpClient` gained `delete(path, responseType)` for the one endpoint that answers a bodyless DELETE with content. The existing `delete(path)`, `delete(path, queryParams)` and `delete(path, body, responseType)` are unchanged; the new overload is unambiguous against them because a `Type` is never a `Map`.

## [1.6.0] - 2026-09-10

Brings this client level with lettr-php: template modules, the folders endpoint, preparation status, and idempotent sends. Everything is additive - code written against 1.5.1 keeps compiling and sends identical requests.

### Added

- **`lettr.folders().list()`** - the folders templates are filed into, each with its `purpose` and `templatesCount`. This is what `CreateTemplateOptions.folderId()` was missing: nothing else returned a folder id, so a caller either omitted it and accepted whichever folder the API picked, or hardcoded an integer read out of an app URL. Read-only, because deleting a folder moves or deletes the templates inside it.
- **`TemplatePurpose`** (`TRANSACTIONAL`, `CAMPAIGN`) on `CreateTemplateOptions`, on every template response, and as a `ListTemplatesParams` filter.
- **`TemplatePreparationStatus`** (`PENDING`, `READY`, `FAILED`) on every template response, with `isSettled()`.

  `isSettled()` rather than `isReady()` on purpose: it answers "is what I sent what will go out", which is not the same question as "can I send this". After an *update* the previous render stays in place, so a pending template is still sendable - it is serving the old content.

  Both getters default when the API omits the field - `TRANSACTIONAL` and `READY` - because on a deployment that predates them every template with HTML was simply usable. Defaulting to `PENDING` would make an older API look like a stalled queue.
- **`ListTemplatesParams.folderId()`** - one `perPage(100)` call reconciles a whole bulk import instead of a detail call per template, each dragging the full HTML payload against the same rate limit. A folder outside the resolved project is a 404, not an empty list, so a typo cannot be misread as "nothing is there yet".
- **`emails().send(options, idempotencyKey)`** - a second overload, so existing single-argument calls are untouched. Reuse the key when you retry and the API returns the original result instead of delivering a second email; `CreateEmailResponse.isReplayed()` says when that happened.

  You choose the key; the SDK never generates one. It only works if both attempts use the same value, and the SDK does not retry - one `send()` is one HTTP request - so the retry is yours. A malformed key throws `IllegalArgumentException` **before any request goes out**; `IdempotencyKeys.isValid()` is public for callers deriving keys from their own ids.
- **`IdempotencyInProgressException`** and **`IdempotencyConflictException`**, both extending `LettrApiException` so existing handlers keep working. The first carries `getRetryAfter()` and must be retried with the *same* key; the second means that key was used with a different payload and will fail identically forever.

### Notes

- Keys are scoped per team **and** API key, so the same string through a different API key is a different key. The provider retains one for 24 hours.
- `HttpClient` gained `postWithHeaders()` and a small `ApiResponse<T>` holder for the one place a response header carries meaning. The existing `post()` / `get()` / `put()` methods are unchanged.

## [1.5.1] - 2026-08-15

### Fixed

- Corrected the segment condition documentation on `SegmentConditionGroup` and `SegmentConditionsInput`: conditions **within a group** are joined by `OR`, and **groups** are joined by `AND` — i.e. `(A OR B) AND (C OR D)`. The previous Javadoc stated the inverse. No behaviour change — the API has always evaluated segments this way, and no code paths were touched. Worth a read if you built a segment against the old description, since it may target a wider or narrower audience than you intended.

## [1.5.0] - 2026-08-14

Covers the reworked bulk contact import (TPL-2105) and the duplicate-create fix. Everything here is additive — code written against 1.4.0 keeps compiling and sends the exact same payloads.

### Added

- **Per-contact bulk create.** `BulkCreateAudienceContactsOptions` supports a second request shape where each contact carries its own properties, lists and topic subscriptions, alongside the original flat `emails` list. Exactly one of the two must be filled in

  ```java
  BulkCreateAudienceContactsOptions.builder()
      .contacts(List.of(
          BulkAudienceContactRow.builder()
              .email("cara@example.com")
              .properties(Map.of("plan", "pro"))
              .build(),
          BulkAudienceContactRow.builder()
              .email("dan@example.com")
              .topic(AudienceTopicSubscription.optOut("01h-promos"))
              .build()))
      .listIds(List.of("01h-everyone"))
      .updateExisting(true)
      .build();
  ```
- `BulkAudienceContactRow` (builder: `email`, `properties`, `listIds`, `topics`/`topic`) and `AudienceTopicSubscription` (with the `optIn(id)` / `optOut(id)` constructors), plus the `AudienceTopicSubscriptionState` enum (`OPT_IN`, `OPT_OUT`)
- `AudienceTopicSubscriptionState` says what a request should *do* with a topic and is deliberately separate from `AudienceTopicDefaultSubscription`, which describes how a topic behaves for a contact that says nothing. An `optOut` on a topic whose default is opt-out suppresses the auto-subscription in the same request instead of needing a second call
- **Batch-wide `listIds` and `topics`,** plus `updateExisting`, on `BulkCreateAudienceContactsOptions`. Batch-wide lists and topics are unioned into every row; a row-level property key or opt-out wins over the batch-wide value. `updateExisting(true)` merges properties (submitted keys overwrite, absent keys are preserved) and allows dropping a subscription. It is only serialized when `true`, so a legacy payload stays byte-identical
- **Bulk create now reports what happened per row.** `BulkCreateAudienceContactsResponse` gains `getUpdated()`, `getErrorCount()`, `getErrors()` (`BulkAudienceContactError` — `index`, `email`, `errorCode`, `error`) and `getContacts()` (`BulkAudienceContactRef` — `id`, `email`, `created`), plus `hasErrors()`, `getContactIds()` and `findIdFor(email)`. `getCreated()` and `getAlreadyExisted()` keep their exact meaning, and the collection getters never return `null`, so the response also reads a pre-TPL-2105 body

  A bulk create can **partially succeed**: rows that fail validation are skipped and returned in `getErrors()` while the rest of the batch commits, and the call still returns HTTP 201. Check `hasErrors()` — a call that returns without throwing does not mean every row landed

  Note that `getAlreadyExisted()` and `getUpdated()` overlap by design. They answer different questions ("was the address already in the audience?" vs "did this request change the contact?"), so they do not sum to the row count: a contact that already existed and got attached to a list is counted in both
- `BulkAudienceContactErrorCode` enum (`missing_email`, `invalid_email`, `invalid_property_value`, `unknown_property_key`, `unknown_list`, `unknown_topic`, `invalid_topic_subscription`) with `fromWire(String)`. `BulkAudienceContactError.getErrorCode()` stays a raw `String` so a code added server-side survives; `getCode()` gives the typed form and returns `null` for an unknown code
- **Bulk topic subscribe/unsubscribe** — 2 new methods on `audience().contacts()`, mirroring the existing `bulkAttachToLists` / `bulkDetachFromLists` pair:
  - `bulkSubscribeToTopics(BulkContactTopicsOptions)` — `POST /audience/contacts/topics/bulk`, returns `BulkSubscribeContactsResponse` (`subscribed`, `alreadySubscribed`, `totalPairs`)
  - `bulkUnsubscribeFromTopics(BulkContactTopicsOptions)` — `DELETE /audience/contacts/topics/bulk` with a request body, returns `BulkUnsubscribeContactsResponse` (`unsubscribed`, `totalPairs`). Pairs that do not exist are ignored

  Both process every `contactIds` × `topicIds` combination (up to 1000 × 50). Feed them `getContactIds()` from a bulk create — no id lookup needed
- `ContactAlreadyExistsException` — thrown by `audience().contacts().create()` when the email is already in the team's audience. It carries the colliding `getEmail()`. This is a client-correctable condition, **not** an outage: do not retry it; update the existing contact, or use `bulkCreate()` with `updateExisting(true)`

### Changed

- Creating a contact whose email already exists now throws `ContactAlreadyExistsException` (HTTP 409, `resource_already_exists`). The API previously let this escape as HTTP 500 with the misleading `send_error` code, which arrived as a plain `LettrApiException`. **If your retry policy retries 5xx, duplicate creates are no longer retried** — which was pointless anyway. Any error mapping or docs of yours that name `send_error` for this endpoint should be corrected. The exception extends `LettrApiException`, so existing `catch (LettrApiException)` / `catch (LettrException)` handlers catch it unchanged, and a 409 with any other error code stays a plain `LettrApiException`
- `BulkCreateAudienceContactsOptions.getEmails()` is annotated `@Nullable` instead of `@Nonnull`, since it is now absent when the `contacts` shape is used. Source- and binary-compatible; only a static analyzer's view of it changes

## [1.4.0] - 2026-05-28

### Added

- `CampaignDetail` — detailed view of a campaign returned by `campaigns().get(id)`. Extends `CampaignView` and adds `getHtmlContent()`. `CampaignDetail` IS-A `CampaignView`, so callers that assign the `get()` result to a `CampaignView` variable keep working

### Changed

- `Campaigns.get(String)` return type narrowed from `CampaignView` to `CampaignDetail`. The rendered HTML is exposed via `CampaignDetail.getHtmlContent()`; existing `get(...).getHtmlContent()` callers are source-compatible
- `CampaignView` no longer carries an `htmlContent` field. The API never populated it on list, send, schedule, or unschedule responses, so its presence on the base type was misleading — calls like `lettr.campaigns().send(id).getHtmlContent()` no longer compile (the branch was always dead anyway)

## [1.3.0] - 2026-05-28

### Added

- **Campaigns** service covering six endpoints, reached via `lettr.campaigns()`:
  - `list()` / `list(ListCampaignsParams)` — paginated list with optional `status` filter (`GET /campaigns`)
  - `get(id)` — single campaign with rendered `htmlContent` (`GET /campaigns/{id}`)
  - `listEvents(id)` / `listEvents(id, ListCampaignEventsParams)` — cursor-paginated engagement events (`GET /campaigns/{id}/events`)
  - `send(id)` — dispatch a draft now (`POST /campaigns/{id}/send`)
  - `schedule(id, ScheduleCampaignOptions)` — schedule or reschedule (`POST /campaigns/{id}/schedule`)
  - `unschedule(id)` — cancel a scheduled send (`POST /campaigns/{id}/unschedule`)
- `CampaignStatus` and `CampaignEventType` enums (with `getValue()` for query building), plus `CampaignView`, `CampaignStats`, `CampaignEvent`, and `CampaignPagination` models
- Unit tests covering campaign Gson deserialization, enum round-tripping, query-param building, and argument validation

### Changed

- `HttpClient.post(String path, Type responseType)` — new no-body overload, used by `Campaigns.send` / `unschedule` instead of passing a dummy empty map
- `HttpClient.encodePathSegment(String)` — percent-encodes path segments so callers can safely interpolate arbitrary identifiers; adopted by `Campaigns` (id-taking methods) and `Emails.get` / `getScheduled` / `cancelScheduled`
- `USER_AGENT` now reads the SDK version from a generated `com/lettr/version.properties` resource (templated by Gradle from `gradle.properties`) instead of a hardcoded string — single source of truth across releases
- `OffsetPagination` (`com.lettr.core.model`) — shared pagination shape for new code; `ListCampaignsResponse` uses it. `AudiencePagination` is unchanged and remains the return type of the audience list responses (both classes have identical shape)
- `PageParams` (`com.lettr.core.model`) — shared listing parameters for new code; `ListCampaignsParams` composes it. `com.lettr.services.audience.model.PageParams` is unchanged and continues to work for existing audience usage (both classes are behaviourally identical)
- `WireValues.of(Enum)` (`com.lettr.core.util`) reads `@SerializedName` reflectively for URL query building, so enums declare each wire value exactly once
- `Args.requireNonEmpty(name, value)` / `Args.requireNonNull(name, value)` (`com.lettr.core.util`) — shared validators; adopted by `Campaigns` and `ScheduleCampaignOptions`
- `getCampaigns()` / `getEvents()` (and the audience list responses) defensively return `Collections.emptyList()` when the API omits the list field, so `@Nonnull` getters never return null

### Notes

- `CampaignView.htmlContent` is only populated by `get(...)`; it is `null` on list, send, schedule, and unschedule responses
- Campaign events use cursor pagination — keep requesting with `getNextCursor()` until it is `null`; a filtered page may return an empty `events` list with a non-null cursor, meaning more pages remain

## [1.2.0] - 2026-05-25

### Added

- **Audience** namespace covering 33 endpoints across five sub-services, reached via `lettr.audience()`:
  - `lists()` — list, get, create, update, delete, bulk delete
  - `contacts()` — list, get, create (with optional double opt-in), bulk create, update, delete, attach/detach to lists (single + bulk), subscribe/unsubscribe to topics
  - `topics()` — list, get, create, update, delete
  - `properties()` — list, get, create, update, delete
  - `segments()` — list, get, create, update, delete (with full `SegmentOperator` / `SegmentCondition` / `SegmentConditionGroup` modelling)
- `HttpClient.patch(path, body, type)` — used by every audience update endpoint
- `HttpClient.delete(path, body, type)` — used by `/audience/lists/bulk` and `/audience/contacts/lists/bulk`
- `HttpClient.post(path, body)` — void overload for attach/subscribe endpoints that return only `{message}`
- `NullablePropertiesAdapter` — preserves `null` map values when serializing `UpdateAudienceContactOptions.properties`, so the spec's "set a property to null to delete it" semantics actually work
- `UpdateAudiencePropertyOptionsAdapter` — always emits `fallback_value`, so `UpdateAudiencePropertyOptions.withFallbackValue(null)` clears the fallback instead of being silently dropped
- 46 unit tests covering the new audience namespace (Gson deserialization + argument validation)

### Notes

- `UpdateAudienceContactOptions.status(...)` now rejects `BOUNCED`, `COMPLAINED`, and `UNVERIFIED` at builder time — the API only accepts `SUBSCRIBED` / `UNSUBSCRIBED` for updates; the other statuses are server-managed
- `/audience/confirm/{token}` is intentionally not covered (token-flow endpoint)

## [1.1.0] - 2026-04-22

### Added

- `UpdateWebhookOptions.url()` — matches the renamed API field on `PUT /webhooks/{id}`

### Changed

- Webhook event types are now namespaced (e.g. `message.delivery`, `engagement.click`, `generation.generation_failure`). The server emits and accepts the namespaced form on both `POST` and `PUT`. Update any hard-coded event strings in `CreateWebhookOptions.events` / `UpdateWebhookOptions.events`.

### Deprecated

- `UpdateWebhookOptions.target()` / `getTarget()` — use `url()` / `getUrl()`. The builder still accepts `target` for source compatibility and serializes it as `url`, so existing callers keep working.

## [1.0.0] - 2026-04-21

### Added

- JSR-305 `@Nonnull` / `@Nullable` annotations across every public type (params, return values, getters, setters)
- Consistent **(required)** / **(optional)** Javadoc prefix on every builder setter, with constraint info (max length, mutual-exclusion, etc.)
- README section explaining how to tell required vs optional fields
- `compileOnly` dependency on `com.google.code.findbugs:jsr305:3.0.2`

## [0.2.0] - 2026-04-15

Full sync with the Lettr OpenAPI spec. All 27 documented endpoints are now covered.

### Added

- **Emails**: `listEvents()`, `schedule()`, `getScheduled()`, `cancelScheduled()`
- **Domains**: `verify()` with detailed DKIM/CNAME/DMARC/SPF validation results
- **Webhooks**: `create()`, `update()`, `delete()`
- **Templates**: `get()`, `update()`, `delete()`, `getMergeTags()`, `getHtml()`
- **Projects** service with `list()`
- **System** service with `health()` and `authCheck()`
- `CreateEmailOptions`: `cc`, `bcc`, `replyTo`, `replyToName`, `ampHtml`, `tag`, `headers`
- `EmailOptions`: `inlineCss`, `performSubstitutions`
- `EmailEvent`: type-specific fields (`bounceClass`, `targetLinkUrl`, `geoIp`, `userAgentParsed`, etc.) and many missing common properties
- `Domain`: `dmarcStatus`, `spfStatus`, `isPrimaryDomain`, `dnsProvider`
- HTTP client: `PUT` support and `DELETE` with query params
- Test suite (98 tests across 8 files)

### Changed

- `ListEmailsResponse` restructured to match the API's nested `events.data` shape (breaking)
- `GetEmailResponse` restructured to expose `transmissionId`, `state`, `recipients`, `events` (breaking)
- `EmailEvent`: `clickTracking`, `openTracking`, `transactional` now nullable `Boolean` (was primitive `boolean`); `msgSize` now nullable `Integer`
- `CreateEmailOptions`: `subject` no longer required when using `templateSlug`
- `MergeTag` extracted from `CreateTemplateResponse` into its own class; now exposes `type` and `children`

### Fixed

- DKIM record now includes the `headers` field
- DKIM response now includes `signingDomain`

## [0.1.0] - 2026-01-15

Initial release.

### Added

- Initial SDK with `Emails`, `Domains`, `Webhooks`, and `Templates` services
- Basic send, list, and get operations
- Bearer token auth, Gson-based JSON serialization
- Structured exceptions: `LettrException`, `LettrApiException`, `LettrValidationException`

[Unreleased]: https://github.com/lettr/lettr-java/compare/v1.8.0...HEAD
[1.8.0]: https://github.com/lettr/lettr-java/compare/v1.7.0...v1.8.0
[1.7.0]: https://github.com/lettr/lettr-java/compare/v1.6.0...v1.7.0
[1.6.0]: https://github.com/lettr/lettr-java/compare/v1.5.1...v1.6.0
[1.5.1]: https://github.com/lettr/lettr-java/compare/v1.5.0...v1.5.1
[1.5.0]: https://github.com/lettr/lettr-java/compare/v1.4.0...v1.5.0
[1.4.0]: https://github.com/lettr/lettr-java/compare/v1.3.0...v1.4.0
[1.3.0]: https://github.com/lettr/lettr-java/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/lettr/lettr-java/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/lettr/lettr-java/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/lettr/lettr-java/compare/v0.2.0...v1.0.0
[0.2.0]: https://github.com/lettr/lettr-java/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/lettr/lettr-java/releases/tag/v0.1.0
