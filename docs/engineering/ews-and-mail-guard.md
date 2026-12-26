# EWS protocol module + mail-guard engine

Two new pure-Kotlin/JVM modules added to Thunderbird for Android:

| Module | Path | Purpose |
| --- | --- | --- |
| `:mail:protocols:ews` | `mail/protocols/ews/` | Dependency-free Exchange Web Services (SOAP) client + POX Autodiscover |
| `:library:mail-guard` | `library/mail-guard/` | Privacy, anti-tracking, reputation, classification and UX helper engines |

Both modules depend only on the Kotlin stdlib and the JDK (`java.net`, `javax.xml`), so they can be unit-tested
on the JVM without an Android device or emulator.

## 1. EWS client (`net.thunderbird.protocols.ews`)

| File | What it does |
| --- | --- |
| `EwsClient.kt` | SOAP operations: `getFolder`, `listChildFolders`, `findMessages`, `getMessageSummaries`, `getMime`, `sendMime`, `moveItems`, `deleteItems`, `markRead`, `syncFolderItems` |
| `EwsAutodiscover.kt` | POX Autodiscover with redirect following, returns `EwsUrl` / ActiveSync URL / SMTP address |
| `EwsXml.kt` | XML escaping, SOAP envelope builder, DOM helpers (DTD disabled to avoid XXE) |
| `EwsHttpTransport.kt` | Transport interface + `HttpUrlConnectionTransport`; swap in OkHttp or a pinned-cert transport on Android |
| `EwsTypes.kt` | `EwsEndpoint`, `EwsAuth.Basic` / `EwsAuth.Bearer`, `EwsFolder`, `EwsMessageSummary`, `EwsSyncPage`, exceptions |

Authentication: HTTP Basic (on-premises that still allow it) and OAuth 2 bearer tokens (`EwsAuth.Bearer`).
Protocol version defaults to `Exchange2013_SP1` and is configurable through `EwsVersion`.

### Usage sketch

```kotlin
val ews = EwsClient(
    endpoint = EwsEndpoint("https://outlook.office365.com/EWS/Exchange.asmx"),
    auth = EwsAuth.Bearer(accessToken),
)
val inbox = ews.getFolder("inbox")
val page = ews.findMessages(inbox.id, maxItems = 50)
val sync = ews.syncFolderItems(inbox.id, syncState = null)
val mime = ews.getMime(page.first().id)
ews.sendMime(mimeBytes)
ews.markRead(listOf(page.first().id), read = true)
```

## 2. mail-guard engines (`net.thunderbird.mailguard`)

| Requirement | Class(es) | Status |
| --- | --- | --- |
| Plain-text + HTML rendering, image load control | `HtmlSanitizer`, `SanitizeOptions`, `SanitizedEmail.plainText/html` | Engine done |
| Block tracking pixels / on-demand remote resources | `HtmlSanitizer`, `TrackerDetector`, `RemoteContentPolicy` | Engine done |
| CSS sandbox (fixed/sticky, tracking `url()`, `@import`, `@font-face`, `expression()`, z-index clamp) | `CssSanitizer` | Engine done |
| Send HTML mail that may contain `<script>` | `HtmlEmailComposer` (`EmailDraft.allowActiveContent`) | Engine done (note: receiving clients strip scripts) |
| Multi-account signatures | `SignatureManager` | Engine done |
| Local translation of body | `TranslationEngine`, `OfflinePhraseTranslator`, `CachingTranslator` | Engine done, dictionary fallback (not an NMT model) |
| Custom reputation system (history, replies, DKIM pass, contacts) | `ReputationStore`, `ReputationScore` | Engine done, TSV persistence |
| Mail relationship graph | `RelationshipGraph` (+ Graphviz DOT export) | Engine done |
| Local tone / sentiment analysis | `SentimentAnalyzer` | Engine done (lexicon heuristic, not a trained model) |
| Account status panel data | `AccountHealthMonitor` | Engine done |
| Unified inbox | `UnifiedInbox` | Engine done (pure merge function) |
| Undo delete / move | `UndoManager` | Engine done |
| Marketing mail detection | `EmailClassifier` | Engine done |
| Smart notification noise reduction + one-key switch | `NotificationFilter`, `NotificationSettings` | Engine done |
| UI refresh | `DesignTokens` | Tokens only, UI layer not wired |

### Usage sketch (reader pipeline)

```kotlin
val sanitized = HtmlSanitizer().sanitize(rawHtml, SanitizeOptions(allowRemoteImages = false))
val text = sanitized.plainText
val html = sanitized.html // tracking pixels replaced by 1x1 placeholder with data-original-src
val classifier = EmailClassifier()
val classification = classifier.classify(
    MailFeatures(
        fromAddress = sender,
        subject = subject,
        bodyText = sanitized.plainText,
        headers = headers,
        trackingPixelCount = sanitized.trackingPixels.size,
    ),
)
val decision = NotificationFilter().evaluate(classification, reputationStore.score(sender))
```

## 3. Tests

33 JUnit 4 tests cover SOAP request building, response/error parsing, Autodiscover redirects, HTML/CSS
sanitizing, tracker blocking, reputation scoring/persistence, graph, sentiment, classifier, notification
filter, signatures, undo, account health, unified inbox, composer and offline translation.

Verified locally with `kotlinc 2.5.0` and a JVM (no Android SDK needed):

```bash
kotlinc mail/protocols/ews/src/main/kotlin mail/protocols/ews/src/test/kotlin \
        library/mail-guard/src/main/kotlin library/mail-guard/src/test/kotlin \
        -cp junit-4.13.2.jar:hamcrest-core-1.3.jar -d out
java -cp out:kotlin-stdlib.jar:junit-4.13.2.jar:hamcrest-core-1.3.jar org.junit.runner.JUnitCore \
        net.thunderbird.protocols.ews.EwsClientTest \
        net.thunderbird.mailguard.HtmlSanitizerTest \
        net.thunderbird.mailguard.PrivacyAndIntelligenceTest
# OK (33 tests)
```

## 4. Not wired yet

These parts require the Android/Compose build and were intentionally left for the next step:

- `BackendManager` / `BackendsDiModule`: no `"ews"` `BackendFactory` yet, account storage still expects an
  `imap://` / `pop3://` store URI, and the account setup wizard has no Exchange/EWS flow or OAuth consent UI.
- No Android `View`/Compose screens (reader toolbar, account status panel, relationship map, undo snackbar)
  were added; `DesignTokens` only carries colors/spacing/shape values for that work.
- Real on-device neural translation / sentiment models are not bundled; the shipped implementations are a
  dictionary translator and a lexicon analyzer behind pluggable interfaces.
- Full Gradle build was not run here (needs JDK 21 + Android SDK).