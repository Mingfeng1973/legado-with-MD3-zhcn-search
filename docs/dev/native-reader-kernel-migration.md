# Native reader kernel migration

## Goal and boundary

Keep the current Compose reader UI and all feature entry points. Replace the continuous-scroll
text body kernel (page window, drawing, touch routing for scroll, fling, chapter-boundary
resistance, and commit timing) with a native Android View engine. The original paged/curl
readers, PDF path, menus, sheets, selection menu, search, TOC, read-aloud, bookmarks, AI,
translation and settings stay as the feature layer.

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
   `ScrollPageStack`; keep paged/curl, PDF, menus and feature controllers.

## Verification expectations

- Compile app core/comic variants.
- Run reader core unit tests (navigation, scroll policy, selection geometry, accessibility,
  visible text position).
- Device matrix: single/long window, chapter boundary resistance/snap, target page turns,
  TOC search hits, selection and menu actions, read-aloud follow, bookmarks, font/theme/
  background image/night/e-ink, rotation/multi-window, return stack, PDF untouched.
- Use `ReaderPerfTrace` markers and frame/screenshot probes for parity; do not judge the
  native swap from an APK build alone.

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
  View. Fixed background, page chrome and the Compose pointer/gesture loop still own their
  existing paths.
- The old Compose scroll draw closure and fallback switch have been removed; the
  AndroidView is the only continuous-scroll draw path. Compile-only CI on the WIP branch
  succeeded after this removal. Remaining work: native gesture ownership, selection
  handles/magnifier, Compose interop effects (haze/backdrop sampling, ancestor
  alpha/transforms), fixed background/page chrome, and device frame/screenshot parity.
- Device smoke test on the installed debug variant: the test TXT opened in the original
  reader, the native body rendered text, accessibility scrolling advanced pages and
  updated the page indicator, and the original reader menu opened over it. Raw swipe/fling
  quality and selection are still pending, as is the debug rebuild after removing the
  prototype entry.
- The standalone prototype reader entry and Activity were removed after the device test
  showed its chip covering native text. `ReaderNativeGestureRouter` now provides the raw
  Activity-level touch dispatch point; no gesture session is installed yet, so all
  events still use the original Compose path until the complete scroll-mode arbiter is
  ported.

## Native gesture ownership

The continuous-scroll gesture arbiter currently lives inside the Compose
`awaitEachGesture` block in `ReaderCanvasSurface`. Replacing raw touch ownership means
porting the whole scroll-mode arbiter; it cannot be split into per-gesture native
handlers without double-consuming events. The raw dispatch point is
`MainActivity.dispatchTouchEvent` → `ReaderNativeGestureRouter`; a session is registered
only for the scroll-mode reader surface with no menu/sheet owning input.

Scroll-mode behaviours that must be covered before enabling a native session:

- tap zones, menu toggle, double-tap and element-click/long-press actions;
- vertical drag, release velocity, OverScroller fling, chapter-boundary resistance/snap,
  local/long page-window crossing and settle-time host commit;
- selection lifecycle: long-press word start, start/end handle hit-testing and
  dragging, magnifier, clearing, selection-menu anchor and cross-page extension;
- bookmark pull/toggle and its returning hint;
- screen-edge brightness drag/cancel and HUD;
- `onReaderInteraction`, `readerTouchActive`, `readerTouchActive`-dependent settle
  gates, accessibility scroll/turn semantics, and page-commit callbacks;
- paged/curl modes must continue to use the original Compose arbiter until explicitly
  migrated.

The native session must consume a complete gesture once it claims it, deliver a cancel
to Compose if it takes over mid-gesture, and keep the original page-window/selection
geometry in sync. Do not remove the Compose pointer loop or switch the default until the
full scroll-mode behaviour list passes device and regression tests.
