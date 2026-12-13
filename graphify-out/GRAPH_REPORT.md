# Graph Report - aether-chat  (2026-12-12)

## Corpus Check
- 168 files · ~133,405 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 27 file(s) not represented in the graph (top: .xml 7, .aar 6, .pom 6)

## Summary
- 2742 nodes · 7412 edges · 205 communities (84 shown, 121 thin omitted)
- Extraction: 93% EXTRACTED · 7% INFERRED · 0% AMBIGUOUS · INFERRED: 554 edges (avg confidence: 0.86)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `e731bf37`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- hfSource
- file
- TalkScreenshotTest.kt
- IsolatedScriptRunner.kt
- Network.kt
- GgufTensorType
- ExpertPaths
- parseMarkdown
- ChatStats
- Aether Chat: build plan
- AppDatabase.kt
- LibraryViewModel
- LibraryActions
- TalkScreenshotTest.kt
- Query
- ChatsViewModel.kt
- GgufTest
- ToolCall
- WebSearch.kt
- ConversationRepository
- ModelEntity
- TalkTurnEntity
- .choose
- ScriptSandbox.kt
- UserTranscriber
- Composable
- DuplexHostTest
- ChatMessage
- ChatViewModel
- DownloadEntity
- DownloadRepository
- SearchSandboxDeviceTest
- ScreenshotTest.kt
- ChatSearchDaoTest.kt
- Downloader
- GgufReader
- AgentTools
- AppSettingsStore
- MoeChatDeviceTest
- EngineHost.kt
- DownloaderTest.kt
- DuplexHost
- DuplexFiles.kt
- AarDuplex
- defaultModelSettings
- ThinkingSplitterTest
- AppDrawer.kt
- TalkViewModel
- AttachmentStore
- planContext
- ChatTemplateDeviceTest
- TalkService
- bench-vs-litert.sh
- AppContainer.kt
- await
- HuggingFace.kt
- .parse
- Variants.kt
- ChatScreen.kt
- TalkEnd
- ModelSettingsEntity
- ScreenshotTest
- Listener
- snippet
- Backend
- Manual checks
- stopOf
- app/build.gradle.kts
- TalkOptions
- Text
- LibraryViewModel.kt
- AudioRoute.kt
- DownloadRunTest
- TalkRecorder
- Cache reuse between turns
- SearxSearch
- pin-engine.sh
- phone-test.sh
- engine-local.sh
- bench-vs-llama.sh
- DownloadStateTest.kt
- ExpertFilesDeviceTest
- HuggingFaceClientTest
- VariantsTest
- TalkRecorder
- .onCreate
- .openExperts
- DuplexFilesTest
- Test
- TurnAssembler
- MiniCPM5-15B-A2.5B in the app: the first mixture-of-experts model
- MoeChatDeviceTest.kt
- ChatStats
- .startTurn
- .askTavily
- FamilySampling
- DownloadRun
- StepTimer
- fitFor
- Rule
- ExpertRepository.kt
- formatStats
- MoeDeviceTest
- AssistantMessage
- NewChatModelTest
- MiniCpm5GgufTest
- DownloadWorker.kt
- ExpertPackWorker.kt
- SpeechOnsets
- TalkHistory
- LibraryUiState
- DownloadWorker.kt
- .build
- DuplexEvents
- README.md
- 7. Models: catalog, Hugging Face, downloads, files
- Aether Chat
- conversationAsMarkdown
- FakeConversation
- ChatEvent
- AgentTest
- Downloader.kt
- contextLength
- NativeTools.kt
- GgufInfo
- .check
- conversationForEngine
- KeepScreenOn
- Test
- EngineReservationTest
- AppContainer
- 12. Milestones
- FakeEngine
- DownloadNotificationTest.kt
- Factory

## God Nodes (most connected - your core abstractions)
1. `ModelEntity` - 59 edges
2. `EngineHost` - 47 edges
3. `ChatViewModel` - 44 edges
4. `GgufTensorType` - 41 edges
5. `LibraryViewModel` - 40 edges
6. `ChatMessage` - 36 edges
7. `UiMessage` - 36 edges
8. `ScreenshotTest` - 36 edges
9. `Backend` - 36 edges
10. `Text` - 34 edges

## Surprising Connections (you probably didn't know these)
- `Conversations` --references--> `ChatSearchDaoTest`  [INFERRED]
  docs/manual-checks.md → app/src/androidTest/java/dev/aether/chatapp/ChatSearchDaoTest.kt
- `X0. Learn on the phone first (gate)` --references--> `MoeDeviceTest`  [INFERRED]
  docs/moe.md → app/src/androidTest/java/dev/aether/chatapp/MoeDeviceTest.kt
- `X0 results (2026-12-12, iQOO 13, on battery, engine 4b0b2d1)` --references--> `MoeDeviceTest`  [INFERRED]
  docs/moe.md → app/src/androidTest/java/dev/aether/chatapp/MoeDeviceTest.kt
- `X5. The catalog` --references--> `CatalogModel`  [INFERRED]
  docs/moe.md → app/src/main/java/dev/aether/chatapp/core/models/catalog/Catalog.kt
- `M2: the model library` --references--> `ChatTemplateDeviceTest`  [INFERRED]
  PLAN.md → app/src/androidTest/java/dev/aether/chatapp/ChatTemplateDeviceTest.kt

## Import Cycles
- None detected.

## Communities (205 total, 121 thin omitted)

### Community 1 - "file"
Cohesion: 0.14
Nodes (5): TalkServiceDeviceTest, ChatRole, ASSISTANT, SYSTEM, USER

### Community 2 - "TalkScreenshotTest.kt"
Cohesion: 0.20
Nodes (5): TalkStats, TalkTurn, talkMetrics(), TalkMetricsLine, TalkScreenshotTest

### Community 3 - "IsolatedScriptRunner.kt"
Cohesion: 0.11
Nodes (5): CodeSandboxService, ScriptRequest, IsolatedScriptRunner, ServiceConnection, trimSandboxFiles()

### Community 4 - "Network.kt"
Cohesion: 0.13
Nodes (9): kindOf(), NetworkKind, networkKind(), NetworkCallback, METERED, NONE, UNMETERED, waitingLabel() (+1 more)

### Community 6 - "GgufTensorType"
Cohesion: 0.05
Nodes (36): GgufTensorType, BF16, F16, F32, F64, I16, I32, I64 (+28 more)

### Community 8 - "parseMarkdown"
Cohesion: 0.06
Nodes (36): alignOf(), Bullet, CellAlign, CENTER, END, START, cells(), Code (+28 more)

### Community 9 - "ChatStats"
Cohesion: 0.13
Nodes (16): ChatStats, ExpertStats, FinishReason, CANCELLED, END_OF_TURN, LENGTH, STOP, MessageState (+8 more)

### Community 10 - "Aether Chat: build plan"
Cohesion: 0.12
Nodes (17): 10. Screens, 11.1 On the PC (JVM unit tests, `./gradlew test`), 11.2 On the phone (instrumented tests, `scripts/phone-test.sh`), 11.3 By hand, per milestone, 11. Testing, 13. Decisions for seshu (defaults in bold, used until decided), 1. Scope, 2. Ground rules (+9 more)

### Community 11 - "AppDatabase.kt"
Cohesion: 0.11
Nodes (5): AppDatabase, bitsToBackends(), ConversationEntity, ModelSettingsDao, ModelSettingsEntity

### Community 12 - "LibraryViewModel"
Cohesion: 0.07
Nodes (10): HfSort, DOWNLOADS, LIKES, RELEVANCE, UPDATED, Checking, Failed, LibraryViewModel (+2 more)

### Community 13 - "LibraryActions"
Cohesion: 0.26
Nodes (15): Chip(), compact(), HiddenVariants(), QualityDots(), RecommendedCard(), RepoContent(), RepoHeader(), StatusLine() (+7 more)

### Community 15 - "TalkScreenshotTest.kt"
Cohesion: 0.09
Nodes (7): Failed, Idle, NoFiles, Opening, Ready, Stopping, TalkState

### Community 16 - "Query"
Cohesion: 0.11
Nodes (3): ConversationDao, MessageDao, ModelDao

### Community 19 - "ToolCall"
Cohesion: 0.30
Nodes (6): arguments(), messagesJson(), storedCall(), ToolCall, toolResultMessage(), NativeToolsTest

### Community 20 - "WebSearch.kt"
Cohesion: 0.19
Nodes (11): failed(), firstLink(), htmlText(), Link, paragraph(), parseSearxHtml(), parseSearxJson(), parseTavilyJson() (+3 more)

### Community 22 - "ModelEntity"
Cohesion: 0.14
Nodes (5): ModelEntity, Imported, Model, ModelRepository, Predictor

### Community 23 - "TalkTurnEntity"
Cohesion: 0.15
Nodes (4): TalkDao, TalkEntity, TalkTurnEntity, FakeDao

### Community 24 - ".choose"
Cohesion: 0.22
Nodes (10): Device, Headset, HeadsetKind, BLUETOOTH, SPEAKER, USB, WIRED, HeadsetPolicy (+2 more)

### Community 25 - "ScriptSandbox.kt"
Cohesion: 0.16
Nodes (3): SandboxContextFactory, ScriptSandbox, ScriptTooLong

### Community 27 - "Composable"
Cohesion: 0.19
Nodes (25): TalkSummary, HeardLine, BottomBar(), Captions(), EndCard(), endReasonShort(), FileRow(), HeardRow() (+17 more)

### Community 28 - "DuplexHostTest"
Cohesion: 0.16
Nodes (3): TalkOptions, DuplexHostTest, Rig

### Community 29 - "ChatMessage"
Cohesion: 0.15
Nodes (8): EngineApiDeviceTest, EngineHostTest, ReplyServiceTest, ChatMessage, LoadOpts, Sampling, LocalModel, M4: settings, backends, life on a phone

### Community 32 - "DownloadEntity"
Cohesion: 0.09
Nodes (3): DownloadDao, DownloadEntity, FakeDao

### Community 40 - "AgentTools"
Cohesion: 0.22
Nodes (10): AgentTools, countOf(), Done, FileResult, Missing, NeedsConfirm, Text, ToolStep (+2 more)

### Community 44 - "EngineHost.kt"
Cohesion: 0.09
Nodes (25): Backend, CPU, DSP, GPU, closeLocked(), EngineHost, EngineInfo, EngineReservation (+17 more)

### Community 46 - "DuplexHost"
Cohesion: 0.21
Nodes (4): DuplexHost, LiveTalk, Talking, EngineReservation

### Community 48 - "DuplexFiles.kt"
Cohesion: 0.08
Nodes (25): Bad, DuplexFiles, DuplexIdentify, DuplexRole, EARHEAD, MMPROJ, MODEL, SIDECAR (+17 more)

### Community 49 - "AarDuplex"
Cohesion: 0.11
Nodes (3): AarDuplex, DuplexConversation, TalkRoute

### Community 51 - "ThinkingSplitterTest"
Cohesion: 0.22
Nodes (4): promptOpensThinking(), ThinkingSplitter, ThinkingSplitterTest, X6. On the phone by hand

### Community 52 - "AppDrawer.kt"
Cohesion: 0.15
Nodes (18): ChatSearchHit, ConversationSummary, AgeGroup, ageGroup(), MONTH, OLDER, TODAY, WEEK (+10 more)

### Community 53 - "TalkViewModel"
Cohesion: 0.07
Nodes (11): TalkDevice, AUTO, CPU, DSP, GPU, HotWindow, TalkSettings, TalkTab (+3 more)

### Community 54 - "AttachmentStore"
Cohesion: 0.18
Nodes (7): AttachedFile, AttachmentStore, PendingFile, safeName(), uniqueName(), validFileName(), ImportProgress

### Community 55 - "planContext"
Cohesion: 0.39
Nodes (3): planContext(), PlannedContext, ContextPlannerTest

### Community 58 - "bench-vs-litert.sh"
Cohesion: 0.22
Nodes (12): AETHER, cool(), COOL_C, hottest(), litert_run(), LLAMA_BENCH, bench-vs-litert.sh script, STATE_CMD (+4 more)

### Community 62 - "HuggingFace.kt"
Cohesion: 0.17
Nodes (10): HfAuthException, HfCardData, HfException, HfGguf, HfLfs, HfModel, HfRepo, HfSearchPage (+2 more)

### Community 64 - "Variants.kt"
Cohesion: 0.10
Nodes (23): ModelSupport, EXPERIMENTAL, SUPPORTED, UNSUPPORTED, Fit, COMFORTABLE, TIGHT, TOO_LARGE (+15 more)

### Community 66 - "TalkEnd"
Cohesion: 0.13
Nodes (13): TalkEnd, AUDIO_ENDED, CLOSED, CONTEXT, FAILED, HEADPHONES_REMOVED, INTERRUPTED, MIC_LOST (+5 more)

### Community 67 - "ModelSettingsEntity"
Cohesion: 0.19
Nodes (15): ChatSettingsContent(), ChatSettingsScreen(), bytesLabel(), BackendPills(), SectionTitle(), SwitchRow(), DownloadRow(), ExpertRow() (+7 more)

### Community 69 - "ScreenshotTest"
Cohesion: 0.26
Nodes (8): UiMessage, ChatActions, ChatContent(), ChatTopBar(), MenuItem(), ModelTitle(), ChatUiState, ScreenshotTest

### Community 72 - "Listener"
Cohesion: 0.25
Nodes (3): Ended, Listener, TalkResult

### Community 73 - "snippet"
Cohesion: 0.29
Nodes (4): plainText(), Snippet, snippet(), ChatSearchTest

### Community 74 - "Backend"
Cohesion: 0.35
Nodes (6): ToolArgs, ToolCallBody, Catalog, CatalogCompanion, CatalogFile, CatalogModel

### Community 76 - "Manual checks"
Cohesion: 0.25
Nodes (8): Conversations, Fresh install, Library and downloads, Manual checks, MiniCPM5 (M7, docs/moe.md), Release, Settings, Talk (M6)

### Community 77 - "stopOf"
Cohesion: 0.19
Nodes (8): Stop, StopAction, FAIL, KEEP_STATE, REQUEUE, RETRY, stopOf(), DownloadStopTest

### Community 78 - "app/build.gradle.kts"
Cohesion: 0.47
Nodes (3): engineFact(), git(), pinnedFact()

### Community 79 - "TalkOptions"
Cohesion: 0.27
Nodes (3): DuplexTestFiles, DuplexOpener, DuplexPaths

### Community 80 - "Text"
Cohesion: 0.31
Nodes (9): Text, ChangeCard(), Composer(), oneDecimal(), SearchCard(), StatColumn(), StatsPanel(), ToolChip() (+1 more)

### Community 81 - "LibraryViewModel.kt"
Cohesion: 0.12
Nodes (14): HfFile, Checked, FAILS, RUNS, GgufVariant, recommend(), Recommendation, runs() (+6 more)

### Community 84 - "AudioRoute.kt"
Cohesion: 0.14
Nodes (5): AudioRoute, NoHeadphones, RouteState, TalkGuard, BroadcastReceiver

### Community 86 - "TalkRecorder"
Cohesion: 0.29
Nodes (6): cell(), main(), parse_log(), records(), table(), test_name()

### Community 87 - "Cache reuse between turns"
Cohesion: 0.40
Nodes (4): Cache reuse between turns, Cases still to measure (M3), How to look, Measured on the phone

### Community 88 - "SearxSearch"
Cohesion: 0.33
Nodes (4): await(), Reply, SearxSearch, WebSearch

### Community 96 - "bench-vs-llama.sh"
Cohesion: 0.20
Nodes (10): AETHER, ARGS, COOL_C, find_model(), LLAMA_BENCH, ROUNDS, bench-vs-llama.sh script, STATE_CMD (+2 more)

### Community 108 - ".onCreate"
Cohesion: 0.23
Nodes (11): DrawerActions, ChatScreen(), AboutDialog(), BenchmarkDialog(), decodeRate(), EditMessageDialog(), MessageActionsSheet(), ModelSheet() (+3 more)

### Community 109 - ".openExperts"
Cohesion: 0.27
Nodes (3): ExpertMemoryException, PredictorMissingException, ExpertCacheTest

### Community 110 - "DuplexFilesTest"
Cohesion: 0.13
Nodes (8): DuplexFilesTest, Bool, DuplexFixtures, Gguf, Str, StrArray, U32, Value

### Community 112 - "TurnAssembler"
Cohesion: 0.33
Nodes (4): Open, TurnAssembler, TurnAssemblerTest, M6: Talk (full-duplex voice)

### Community 113 - "MiniCPM5-15B-A2.5B in the app: the first mixture-of-experts model"
Cohesion: 0.33
Nodes (4): Decisions (defaults in bold, used until decided), MiniCPM5-15B-A2.5B in the app: the first mixture-of-experts model, Not in this plan, What is different about this model

### Community 116 - "ChatStats"
Cohesion: 0.50
Nodes (3): LiveReply, liveNumbers(), StatsPanelTest

### Community 117 - ".startTurn"
Cohesion: 0.22
Nodes (6): ChangePreview, diffLines(), FileChange, unifiedDiff(), fileTextInContext(), toolStatus()

### Community 119 - ".askTavily"
Cohesion: 0.47
Nodes (4): Hits, Stop, TavilyOutcome, TavilyRequest

### Community 120 - "FamilySampling"
Cohesion: 0.29
Nodes (6): FamilySampling, FamilySamplings, replyBudget(), replyReserve(), thinkingOn(), FamilySamplingTest

### Community 122 - "DownloadRun"
Cohesion: 0.27
Nodes (5): DownloadRun, RunResult, FAILURE, RETRY, SUCCESS

### Community 128 - "ExpertRepository.kt"
Cohesion: 0.11
Nodes (15): Building, ExpertRepository, ExpertState, Missing, PackState, Ready, Stamp, GgufInfo (+7 more)

### Community 134 - "AssistantMessage"
Cohesion: 0.21
Nodes (12): AetherMark(), AssistantMessage(), EmptyChat(), MessageList(), SmallAction(), StatusNote(), SuggestionCard(), ToolResultMessage() (+4 more)

### Community 135 - "NewChatModelTest"
Cohesion: 0.35
Nodes (3): modelForNewChat(), switchEmptyChat(), NewChatModelTest

### Community 141 - "DownloadWorker.kt"
Cohesion: 0.25
Nodes (7): Downloads that Android lets run: a plan, Not in scope, Size, Tests, The fix: user-initiated data transfer jobs, The problem, Unknowns to settle on the phone before building all of it

### Community 144 - "ExpertPackWorker.kt"
Cohesion: 0.10
Nodes (3): ReplyService, MainActivity, Known gaps

### Community 151 - "LibraryUiState"
Cohesion: 0.30
Nodes (9): DeleteDialog(), LibraryActions, LibraryBar(), LibraryContent(), LibraryScreen(), TokenDialog(), SearchContent(), DiskInfo (+1 more)

### Community 152 - "DownloadWorker.kt"
Cohesion: 0.15
Nodes (3): AetherChatApp, DefaultLifecycleObserver, DownloadActionReceiver

### Community 153 - ".build"
Cohesion: 0.26
Nodes (3): DownloadNotification, DownloadWorker, Design

### Community 159 - "README.md"
Cohesion: 0.15
Nodes (7): Against llama.cpp, App runs, Backends and the app's measurements, Defaults, Network note, Pinned engine, build-llama-cpp.sh script

### Community 160 - "7. Models: catalog, Hugging Face, downloads, files"
Cohesion: 0.29
Nodes (7): 7.1 Where files live, 7.2 The catalog, 7.3 Hugging Face client, 7.4 Will this file run? (the GGUF header reader), 7.5 Downloads, 7.6 Import and delete, 7. Models: catalog, Hugging Face, downloads, files

### Community 161 - "Aether Chat"
Cohesion: 0.29
Nodes (7): Aether Chat, Build, How fast, Layout, Models, Talk, Test

### Community 163 - "FakeConversation"
Cohesion: 0.12
Nodes (7): EngineEnd, CLOSED, CONTEXT, FAILED, MIC_LOST, STOPPED, FakeConversation

### Community 165 - "ChatEvent"
Cohesion: 0.57
Nodes (3): ChatEvent, Done, Failed

### Community 173 - "AgentTest"
Cohesion: 0.17
Nodes (12): afterLine(), isToolResult(), lastLineJson(), looksLikeToolDraft(), parseDirective(), parseToolCall(), soleJson(), toolInstructions() (+4 more)

### Community 175 - "contextLength"
Cohesion: 0.40
Nodes (6): contextLength(), 3.1 The AAR's Kotlin surface (`dev.aether.Aether`), 3.2 Backends and the models they take, 3.3 Gaps that mattered for a chat app, 3. What the engine offers today, 5. What the app asks of the engine (engine work, in `aether-infer`)

### Community 176 - "NativeTools.kt"
Cohesion: 0.18
Nodes (7): callsFromReply(), nativeToolInstructions(), ReplyCalls, tool(), toolsJson(), decodeToolJson(), toolCallFromJson()

### Community 177 - "GgufInfo"
Cohesion: 0.31
Nodes (5): ModelScanner, buildExpertPack(), gb(), ExpertPackWorker, X2. The companion files

### Community 180 - ".check"
Cohesion: 0.27
Nodes (6): NotAPredictor, Other, PredictorCheck, PredictorFile, Tested, WrongModel

### Community 192 - "Test"
Cohesion: 0.32
Nodes (4): recentThinking(), spokenTime(), thinkingLabel(), ReplyProgressTest

### Community 194 - "AppContainer"
Cohesion: 0.40
Nodes (5): AppContainer, 6.1 Stack, 6.2 Modules and layers, 6.3 Data model (Room), 6. Architecture

### Community 195 - "12. Milestones"
Cohesion: 0.33
Nodes (6): 12. Milestones, M0: the project builds on the engine (from a copy of the sample app), M2: the model library, M3: conversations, M5: a build to keep, M7: the first mixture-of-experts model (MiniCPM5-15B-A2.5B)

## Knowledge Gaps
- **135 isolated node(s):** `SYSTEM`, `USER`, `ASSISTANT`, `COMPLETE`, `STREAMING` (+130 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 612 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **121 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `ModelEntity` connect `ModelEntity` to `ExpertRepository.kt`, `TalkScreen.kt`, `AssistantMessage`, `NewChatModelTest`, `AppDatabase.kt`, `LibraryViewModel`, `ChatSheets.kt`, `Query`, `ChatsViewModel.kt`, `LibraryUiState`, `ChatMessage`, `ChatViewModel`, `ChatViewModel.kt`, `DownloadEntity`, `ScreenshotTest.kt`, `ChatComposer.kt`, `EngineHost.kt`, `assertequals`, `defaultModelSettings`, `ModelSettingsEntity`, `ScreenshotTest`, `LibraryViewModel.kt`, `ExpertFilesDeviceTest`, `.onCreate`, `FamilySampling`?**
  _High betweenness centrality (0.059) - this node is a cross-community bridge._
- **Are the 10 inferred relationships involving `EngineHost` (e.g. with `MoeChatDeviceTest` and `.refusesWithoutThePredictorOrTheMemory()`) actually correct?**
  _`EngineHost` has 10 INFERRED edges - model-reasoned connections that need verification._
- **What connects `SYSTEM`, `USER`, `ASSISTANT` to the rest of the system?**
  _135 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `file` be split into smaller, more focused modules?**
  _Cohesion score 0.13793103448275862 - nodes in this community are weakly interconnected._
- **Why does `EngineHost` connect `EngineHost.kt` to `ExpertRepository.kt`, `file`, `ExpertFilesDeviceTest`, `AppContainer`, `EngineReservationTest`, `ChatEvent`, `AppSettingsStore`, `MoeChatDeviceTest`, `ExpertPackWorker.kt`, `ChatStats`, `ModelEntity`, `ChatTemplateDeviceTest`, `ChatMessage`, `README.md`?**
  _High betweenness centrality (0.047) - this node is a cross-community bridge._
- **Should `IsolatedScriptRunner.kt` be split into smaller, more focused modules?**
  _Cohesion score 0.10837438423645321 - nodes in this community are weakly interconnected._
- **Why does `AppContainer` connect `AppContainer` to `ExpertRepository.kt`, `IsolatedScriptRunner.kt`, `AppDatabase.kt`, `ConversationRepository`, `ModelEntity`, `TalkHistory`, `DownloadWorker.kt`, `DownloadRepository`, `Downloader`, `AppSettingsStore`, `EngineHost.kt`, `DownloaderTest.kt`, `DuplexHost`, `DuplexFiles.kt`, `AttachmentStore`, `AppContainer.kt`, `HuggingFace.kt`, `Backend`, `TalkOptions`, `AudioRoute.kt`, `SearxSearch`?**
  _High betweenness centrality (0.046) - this node is a cross-community bridge._