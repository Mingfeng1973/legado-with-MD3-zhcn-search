# Native reader kernel migration

## Goal and boundary

Keep the current Compose reader UI and all feature entry points. Replace the continuous-scroll
text body kernel (page window, drawing, touch routing for scroll, fling, chapter-boundary
resistance, and commit timing) with a native Android View engine. The original paged/curl
readers stay on the Compose path; the v125 migration also moves continuous PDF drawing and
touch to native Views while keeping PDF geometry, caches, host protocols, menus, sheets,
selection menu, search, TOC, read-aloud, bookmarks, AI, translation and settings as the
feature layer.

The final state has one text reading surface. The old Compose scroll body is removed after
feature parity is verified. Do not ship a partial native UI as the default.

## Current ownership (important)

- `ReadBook` owns chapter inputs and reading position; `ReadBookController` is the only
  `ReaderRenderCallback` and publishes `ReaderPageWindow` / background state through
  `ReaderSessionViewModel`.
- `ReadBookRouteScreen` owns the viewport measurement, rendering choice, menus, overlays,
  Activity results and lifecycle. The PDF body already uses a separate rendering branch;
  use the same pattern for the native text body.
- `ReaderCanvasSurface` currently mixes:
  - scroll kernel: local/long page windows, scroll offset, fling, resistance, chapter snap,
    settle-time host commit (`ReaderCanvasSurface.kt` around `304-646`, `916-1192`, `2130-2565`);
  - rendering: `ScrollPageStack`, `drawScrollPageContent` and the page draw cache
    (`ScrollPageStack` starts around line 3231);
  - feature interactions: selection gestures/menu, tap zones, element clicks, bookmarks,
    edge brightness, fixed chrome, read-aloud/paged-turn integration.
- Do not read chapter files independently in the native engine. The route and controller
  remain the sources of page windows and reading position.
- The standalone `NativeReadPrototypeActivity` and its manual reader entry were removed
  after the integrated native body opened successfully in a debug build. The saved
  history retains the experiment; production now has one reader body path.

## Mandatory contracts

Native body must consume `ReaderSessionViewModel` page windows/background/redraw state and
use the controller for:

- page turns: `completeComposePageTurn`;
- scroll commits/peeks: `composeScrollPage`, `composeLongScrollPage`,
  `composePrewarmReaderPages`;
- chapter availability/boundary: `hasNextComposeChapter`, `hasPreviousComposeChapter`;
- selection: `showComposeTextActionMenu`, `dismissTextActionMenu`, controller selection
  flows and `composePageTurns` — unconsumed flows lose keyboard/volume/wheel page turns
  because `tryEmit` succeeds without a collector;
- element actions: `onComposeReaderElementClick`, `onComposeReaderElementLongPress`,
  `readAloud` visible-text provider;
- images via the controller image cache.

Page-window mechanics that must stay atomic:

- local/long windows advance via `peekScrollWindow`/`composeLongScrollPageSlice` and only
  commit to the host after motion and touch stop (current 32/150 ms settle policy);
- the host-echo protocol (`pendingPageBase`/`pendingPageWindow`) must stay shared;
- preserve stable-window and long-window modes separately; they have different resistance
  and velocity behavior;
- scroll drawing uses the exact same window/offset as selection, read-aloud and handle
  geometry.

## Ordered implementation

1. **Host seam** — add a text-body host with one engine selection, defaulting to the existing
   `ReaderCanvasSurface`. Do not add a second controller or reader state. Verify compilation
   and existing reader tests.
2. **Headless scroll core** — extract scroll state, crossing reducer, long-window lifecycle,
   resistance/snap and settle commit behind one non-Composable interface used by both bodies
   during migration. Reuse `ReaderScrollPolicy`, `ReaderPageNavigator`,
   `ReaderPageViewportLayout` and `LongScrollPageWindow` rather than duplicating math.
3. **Native renderer** — new `View` draws the current `ReaderPageWindow` (page backgrounds,
   text/image elements, decorations, search/read-aloud highlights). Prefer the existing
   Android Canvas helpers (`ReaderTextDrawRuns`, `ReaderTextBackgroundLoader`,
   `ReaderPageDecorationDrawCache`, `ReaderBookmarkBadgeRenderer`) and the existing
   `ScrollPageDrawCache`. Text/background/image prep can remain off-main. Verify screenshot
   parity and redraw on resume before switching the default.
4. **Input migration** — move scroll drag/fling/resistance into the native body. The gesture
   arbiter is the highest risk: selection handle priority, bookmark pull, edge brightness,
   long-press/tap zones and horizontal paged turns must not be consumed twice. Move the
   whole arbiter or expose explicit feature hooks; do not let two owners interpret the same
   vertical gesture.
5. **Feature parity and switch** — port selection geometry/handles/menu state, search/read
   aloud overlays, element clicks, accessibility semantics and the `reader_content` test
   tag. Keep the old Canvas body as fallback until the full test/screenshot matrix passes.
6. **Delete old scroll kernel** — remove scroll-only state/effects/gesture branches and
  `ScrollPageStack`; keep paged/curl, PDF host protocols, menus and feature controllers.

## Verification expectations

- Compile app core/comic variants.
- Run reader core unit tests (navigation, scroll policy, selection geometry, accessibility,
  visible text position).
- Device matrix: single/long window, chapter boundary resistance/snap, target page turns,
  TOC search hits, selection and menu actions, read-aloud follow, bookmarks, font/theme/
  background image/night/e-ink, rotation/multi-window, return stack, and the new native
  PDF continuous surface.
- Use `ReaderPerfTrace` markers and frame/screenshot probes for parity; do not judge the
  native swap from an APK build alone.

### v125 release-like test channel

The `releaseTest` build type is a no-minify release runtime for gesture/UI comparison. It
builds `assembleAppCoreReleaseTest`, keeps version suffix `-test`, and uses the existing
`.debug` application id because `google-services.json` only has clients for the production
and debug ids. The app label is "阅读·测试". Build it without publishing through
`build-release-for-user.yml` with `test_release=true`; the artifact is
`legado-test-release-apk`. It installs beside the production app, but not beside the old
debug-signed `.debug` test build: uninstall that build once before installing this one.

## Implementation status

- Shared headless rules are in place: `ReaderChapterBoundaryPolicy` and
  `ReaderScrollSettlePolicy`, wired into `ReaderCanvasSurface` with unit tests.
- Native body rendering has started under `feature/reader/nativebody`:
  - `ReaderNativeRenderPlan` computes visible page placements with the same
    current-page-at-scroll-offset model as the old scroll draw loop.
  - `ReaderNativeBodyView` is an Android `View` whose `onDraw` reuses
    `drawScrollPageContent` via `CanvasDrawScope`, so typography, highlights, page
    images and decorations keep the existing visual rules during migration.
  - `drawScrollPageContent` and `isSearchResult` are now module-internal for that reuse.
- The `ScrollPageStack` AndroidView branch is wired into the original reader. It shares
  the existing `ScrollPageDrawCache` and page-image state; `scrollOffset` writes notify
  the View directly through `ReaderNativeScrollOffsetDelegate` instead of going through
  recomposition. Text-background and image prewarm completions explicitly invalidate the
  View. Fixed background and page chrome remain Compose layers; in scroll mode the old
  Compose pointer loop is no longer the touch owner.
- The old Compose scroll draw closure and fallback switch have been removed; the
  AndroidView is the only continuous-scroll draw path. Compile-only CI on the WIP branch
  succeeded after this removal. Remaining work: full device verification of the native
  gesture path, Compose interop effects (haze/backdrop sampling, ancestor alpha/transforms),
  fixed background/page chrome, and device frame/screenshot parity.
- Device smoke test on the installed debug variant: the test TXT opened in the original
  reader, the native body rendered text, accessibility scrolling advanced pages and
  updated the page indicator, and the original reader menu opened over it. Raw swipe/fling
  quality and selection are still pending after the prototype entry was removed.
- The standalone prototype reader entry and Activity were removed after the device test
  showed its chip covering native text. The final raw-touch owner is now the native body
  View itself (`ReaderNativeBodyView`), not an Activity-level interceptor: this keeps
  coordinates exact and lets Compose menus/overlays above the body keep intercepting
  their own touches.
- Inertial-flicker fix (debug-11, build run 51799627406): the native body now reads the
  page list, current top offset and page window at draw time through providers instead
  of only receiving them from AndroidView `update`. A user screen recording showed an
  isolated single-frame wrong page at ~12.12s during a fling (neighbor frames were the
  same page), which matched a one-frame page-window/offset mismatch. After installing
  debug-11, the user confirmed a fling test no longer flashes. The removed prototype
  chip is absent from this build.
- Native scroll gesture port (compile-only run 51805612149; debug-12 build run
  51806714722): `ReaderNativeBodyView` receives the raw `MotionEvent` stream, a remembered
  runtime feeds immutable touch samples into one coroutine per gesture, and the existing
  scroll-mode arbiter was ported to that event source. It covers tap zones/menu and
  element actions, vertical scroll/fling, both local-window paths, chapter-boundary
  resistance/snap, selection start/handle drag/magnifier/menu, bookmark pull and edge
  brightness. In scroll mode the Compose `pointerInput` now returns immediately; paged
  and curl modes keep the original Compose arbiter. The unused Activity
  `ReaderNativeGestureRouter`/dispatch hook were removed. Debug-12 opened the original
  reader with the native body; a real coordinate tap opened the reader menu and the
  Compose close button closed it. The user then manually confirmed on debug-12 that
  slow drag/fling inertia, long-press selection with handles/magnifier, reader menu
  taps/outside-dismiss, bookmark pull and edge-brightness gestures all work. The
  phone-control tool still refuses coordinate swipe/long-press injection, so these were
  manual device checks. A follow-up cleanup (Activity raw-touch hook removal and
  host-dispose gesture cancellation) passed compile-only run 51810235212.

## Native gesture ownership

The continuous-scroll gesture arbiter now receives raw touches from
`ReaderNativeBodyView.onTouchEvent`. `ReaderCanvasSurface` owns a remembered
`ReaderNativeGestureRuntime`; DOWN starts a coroutine, later samples go through a
`Channel`, and the coroutine converts them into `ReaderRawPointerChange` events used by
the ported arbiter. `ReaderCanvasSurface` keeps one `pointerInput` for mounted page/curl
modes, but it returns immediately in scroll mode so the body View is the only scroll
gesture owner. Compose overlays above the body (reader menu dismiss layer, selection
popup, sheets) keep their own touch interception. An Activity-level interceptor was
tried and removed because exact coordinates and overlay hit-testing are safer at the
body View.

Scroll-mode behaviours now routed through the native body (device verification checklist):

- tap zones, menu toggle, double-tap and element-click/long-press actions;
- vertical drag, release velocity, OverScroller fling, chapter-boundary resistance/snap,
  local/long page-window crossing and settle-time host commit;
- selection lifecycle: long-press word start, start/end handle hit-testing and
  dragging, magnifier, clearing, selection-menu anchor and cross-page extension;
- screen-edge brightness drag/cancel and HUD;
- `onReaderInteraction`, `readerTouchActive`-dependent settle gates, accessibility
  scroll/turn semantics, and page-commit callbacks;
- paged/curl modes are intentionally outside the v125 migration scope and continue to use
  the original Compose arbiter. The user only reads in continuous-scroll mode.

Bookmark pull/toggle is paged/curl-only. `pullBookmark()` passes
`pagedMode = mode != SCROLL`, and `PullBookmarkGesture` requires `pagedMode == true`;
scroll mode did not enable it in v123 either. The paged/curl Compose arbiter keeps that
behaviour.

The native path must still preserve the page-window/selection geometry. Paged/curl modes
are not part of the v125 native acceptance gate.

### v125 cleanup

- The scroll-only branch blocks were removed from the mounted Compose `pointerInput` in
  `ReaderCanvasSurface`: scroll drag/fling/resistance state and both `scrollDrag` event
  bodies are gone. That loop now serves only paged/curl modes and still short-circuits at
  `nativeScrollGestureActive`, so scroll mode cannot reclaim the gesture.
- The native `runReaderNativeGesture` still contains its paged/curl branches from the
  original port. Paged/curl modes are not migrated in v125, so those branches are unused
  for now; the Compose loop remains their only owner.
- `ReaderRawTouchTracker`/`ReaderNativeGestureRuntime` regression tests were added in
  `ReaderNativeGesturesTest` (multi-pointer lift, cancel, session handoff, new-DOWN
  cancellation, native body touch forwarding).

### v125 native PDF continuous surface

- `PdfContinuousReaderSurface` keeps its host signature and all of its cache, prefetch,
  page measurement, anchor, progress and overlay protocols. Only the continuous PDF body
  drawing and raw touch ownership moved.
- `ReaderNativePdfBodyView` draws visible page bitmaps and the detail tile with Android
  Canvas. `ReaderNativePdfBridge` only attaches/invalidates it; bitmaps and
  `PdfPageRenderer` remain owned by the Compose host.
- `ReaderNativePdfGestureController` runs through the shared
  `ReaderNativeGestureRuntime` and preserves pan, pinch centroid, double-tap zoom, tap
  actions, image long-press, edge brightness, horizontal lock and tuned fling. The old PDF
  Compose Canvas/pointerInput was removed; there is no runtime fallback in v125.
- `ReaderNativePdfGestureMathTest` covers single-pointer pan, two-pointer zoom/pan,
  pointer add/lift, cancel and horizontal lock. PDF still has no text selection, handles,
  double-page layout or page-turn animation.
