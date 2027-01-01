# Compose 触摸分发与 ModalBottomSheet 手势：源码级说明

> 适用范围：`AndroidView` 承载传统 View（WebView 等）与 Compose 手势节点共存时的**两条独立路径**——pointer 分发与 nestedScroll。回答"为什么子 View 请求 disallow intercept 能挡住 sheet 拖拽、却挡不住 nestedScroll 位移"。
> **有效性（2026-12-01 核实，仍然有效）**：对应 Compose BOM 2026.08.00（Compose UI 1.12.x / Material3 1.4.x）；证据取 androidx/androidx `androidx-main`（同期文件头 `Copyright 2026`）与官方 API 参考（Last updated 2026-08-12 UTC）。**升级 Compose BOM 后须重新核对第 6 节来源**，以代码为准。
> 工程红线见 [view-compose-interop.md](../project-rules/compose/view-compose-interop.md)；本文只放源码证据，不重复规范条文。

## 1. 两条路径总览

| 路径         | 起点                                                                      | 让 sheet 移动的机制                                                            | disallow intercept 能否挡住                            |
| ------------ | ------------------------------------------------------------------------- | ------------------------------------------------------------------------------ | ------------------------------------------------------ |
| pointer      | Compose `PointerEvent` → `PointerInputEventProcessor` → hit path 上的节点 | `Surface` 上的 `anchoredDraggable` 起拖                                        | **能**：MOVE 在 `Main` pass 被消费后 slop 检测放弃起拖 |
| nestedScroll | 可滚动子组件显式 `dispatchPreScroll/PostScroll`                           | `ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection.dispatchRawDelta()` | **不能**：该连接不读 `isConsumed`                      |

## 2. pointer 路径

### 2.1 `AndroidComposeView` 不向内转发

[源码](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt)：

```kotlin
val processResult = handleMotionEvent(motionEvent)
if (processResult.anyMovementConsumed) {
    parent.requestDisallowInterceptTouchEvent(true)
}
```

这是**向外**通知自己的父 View。该文件没有 `override fun requestDisallowInterceptTouchEvent(...)`；[PointerInputEventProcessor.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerInputEventProcessor.kt) 的 `process(pointerEvent, positionCalculator, isInBounds)` 也没有 disallow 参数。因此直接对 `AndroidComposeView` 调 disallow 不会改变 Compose 内部节点分发。

### 2.2 真正的桥在 `AndroidViewHolder`

[AndroidView.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidView.android.kt) 中 `ViewFactoryHolder : AndroidViewHolder(...)`；[AndroidViewHolder.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidViewHolder.android.kt)：

```kotlin
override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
    onRequestDisallowInterceptTouchEvent?.invoke(disallowIntercept)
    super.requestDisallowInterceptTouchEvent(disallowIntercept)
}

val layoutNode: LayoutNode = run {
    val coreModifier =
        Modifier.nestedScroll(NoOpScrollConnection, dispatcher)
            .semantics(true) {}
            .pointerInteropFilter(this)
            ...
}
```

`init { addView(view) }` 使被包装 View 的 `parent` 就是 `AndroidViewHolder`。[PointerInteropFilter.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/input/pointer/PointerInteropFilter.android.kt) 把回调接成句柄：

```kotlin
public class RequestDisallowInterceptTouchEvent : (Boolean) -> Unit {
    internal var pointerInteropFilter: PointerInteropFilter? = null
    public override fun invoke(disallowIntercept: Boolean) {
        pointerInteropFilter?.disallowIntercept = disallowIntercept
    }
}

val requestDisallowInterceptTouchEvent = RequestDisallowInterceptTouchEvent()
filter.requestDisallowInterceptTouchEvent = requestDisallowInterceptTouchEvent
view.onRequestDisallowInterceptTouchEvent = requestDisallowInterceptTouchEvent
```

链路：`View.OnTouchListener(DOWN)` → `view.parent`（AndroidViewHolder）`.requestDisallowInterceptTouchEvent(true)` → `RequestDisallowInterceptTouchEvent` → `PointerInteropFilter.disallowIntercept = true`。

### 2.3 消费发生在哪个 pass

同一文件，`PointerInteropFilter.onPointerEvent`：

```kotlin
val dispatchDuringInitialTunnel =
    disallowIntercept || isPanStartOrEnd ||
    changes.fastAny { it.changedToDownIgnoreConsumed() || it.changedToUpIgnoreConsumed() } ||
    (hasUnconsumedMove)

if (pass == PointerEventPass.Initial && dispatchDuringInitialTunnel) {
    val shouldConsumeNow = !isMoveEvent || disallowIntercept
    dispatchToView(pointerEvent, shouldConsumeNow)
}
if (pass == PointerEventPass.Main && isMoveEvent &&
    pointerEvent == lastEventDispatchedToInitialPass && disallowIntercept
) {
    changes.fastForEach { it.consume() }
}
```

`Main` pass 的顺序是叶子 → 祖先，所以 AndroidView interop 节点先消费，祖先 sheet 节点随后看到 `isConsumed == true`。`dispatchToView` 另设 `suppressMovementConsumption = !disallowIntercept`；`reset()` 在 UP/PAN_END 时把标记复位。

### 2.4 `anchoredDraggable` 为什么起不了拖

[DragGestureDetector.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/DragGestureDetector.kt)：

```kotlin
val initialDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
```

DOWN 被消费不妨碍拿到 DOWN，但 slop 检测逐事件检查：

```kotlin
val event = awaitPointerEvent()
val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
if (dragEvent.isConsumed) {
    return null
}
```

返回 `null` 即不调用 `onDragStart`。[AnchoredDraggable.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/AnchoredDraggable.kt) 中 `AnchoredDraggableNode : DragGestureNode(...)`，本身没有 `isConsumed` 判断，全部委托给该 detector。

### 2.5 例外：`shareWithSiblings`

`PointerInteropFilterNode.sharePointerInputWithSiblings()` 返回 `filter.pointerInputFilter.shareWithSiblings`，后者恒为 `true`。[PointerEvent.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerEvent.kt) KDoc：

```kotlin
/**
 * If `false`, then this [PointerInputFilter] will not allow siblings under it to respond to
 * events. If `true`, this will have the first chance to respond and the next sibling under will
 * then get a chance to respond as well. This trigger acts at the Layout level, ...
 */
public open val shareWithSiblings: Boolean get() = false
```

这是"View 侧即使兄弟消费也能收到事件"的例外，不反向帮助祖先 sheet 抢回事件。

## 3. nestedScroll 路径

### 3.1 sheet 的手势 modifier 挂在哪

[ModalBottomSheet.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/ModalBottomSheet.kt) 只透传参数（`sheetGesturesEnabled: Boolean = true` → `gesturesEnabled`）。真正的链在 [BottomSheet.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/BottomSheet.kt) 的 `Surface` 上：

```kotlin
.then(
    if (gesturesEnabled) Modifier.nestedScroll(
        remember(state) {
            ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection(
                sheetState = state, orientation = Orientation.Vertical,
                flingBehavior = modalBottomSheetFlingBehavior,
            )
        }
    ) else Modifier
)
.draggableAnchors(state.anchoredDraggableState, Orientation.Vertical) { ... }
.anchoredDraggable(
    state = state.anchoredDraggableState,
    orientation = Orientation.Vertical,
    enabled = gesturesEnabled && state.currentValue != Hidden,
    flingBehavior = modalBottomSheetFlingBehavior,
)
```

没有 `Modifier.draggable`，也没有显式 `pointerInput`；drag handle 只有 `.clickable`（无条件添加）。注意 `nestedScroll` 的启用条件只有 `gesturesEnabled`，比 `anchoredDraggable` 少了 `currentValue != Hidden`。

### 3.2 nestedScroll 直接改 sheet offset

[SheetDefaults.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/SheetDefaults.kt)：

```kotlin
override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    val delta = available.toFloat()
    return if (delta < 0 && source == NestedScrollSource.UserInput) {
        sheetState.anchoredDraggableState.dispatchRawDelta(delta).toOffset()
    } else Offset.Zero
}

override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    val delta = available.toFloat()
    return if (source == NestedScrollSource.UserInput && delta != 0f) {
        sheetState.anchoredDraggableState.dispatchRawDelta(delta).toOffset()
    } else Offset.Zero
}
```

这两处完全不读 `PointerInputChange.isConsumed`，所以 pointer 路径的成功拦截对该路径无效。

### 3.3 为什么 WebView 场景通常没有 nestedScroll delta

- `AndroidViewHolder` 是 `NestedScrollingParent3`，`onNestedPreScroll/PostScroll` 会把 View 侧 delta 经 `dispatcher.dispatchPreScroll/PostScroll` 送进 Compose nestedScroll 链。
- 但 AOSP [WebView.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/webkit/WebView.java) 的类声明 `WebView extends AbsoluteLayout implements OnGlobalFocusChangeListener, OnHierarchyChangeListener, ViewDebug.HierarchyHandler`，**没有** `NestedScrollingChild` / `NestedScrollingChildHelper`。
- [NestedScrollModifier.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/nestedscroll/NestedScrollModifier.kt) 的 `nestedScroll` 只把 connection/dispatcher 接进 node 链，没有 `onPointerEvent` / `awaitPointerEvent`，不会自己把原始拖拽转成 delta。

结论：WebView 内嵌场景通常由 pointer 路径单独决定；换成 Compose `verticalScroll` / `LazyColumn` 作为 sheet 内容时，nestedScroll 路径会成为第二条跟手来源。

## 4. `NestedScrollInteropConnection` 的适用方向

[NestedScrollInteropConnection.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/NestedScrollInteropConnection.android.kt) KDoc：

```kotlin
/**
 * Adapts nested scroll from View to Compose. This class is used by [ComposeView] to bridge nested
 * scrolling across View and Compose. It acts as both:
 * 1) [androidx.core.view.NestedScrollingChild3] ... dispatch scroll deltas up to a consuming parent
 *    on the view side.
 * 2) ... receive deltas from dispatching children on the Compose side.
 */
```

官方 API 参考 [rememberNestedScrollInteropConnection](https://developer.android.com/reference/kotlin/androidx/compose/ui/platform/rememberNestedScrollInteropConnection.composable)：

> enables Nested Scroll Interop between a View parent that implements `androidx.core.view.NestedScrollingParent3` and a Compose child ... `@param hostView` The View that hosts the compose scrollable, this is usually a ComposeView.

方向为「View 父 + Compose 子」；本场景是「View 子 + Compose 父」，不适用，也不能用来阻止 sheet 跟随。

## 5. 一手来源清单

| 主题                                                      | 链接                                                                                                                                                                                                                                                                                                                                            |
| --------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| AndroidComposeView 分发                                   | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt                                                                                                                                                                                         |
| PointerInputEventProcessor                                | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerInputEventProcessor.kt                                                                                                                                                                                     |
| AndroidView / AndroidViewHolder                           | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidView.android.kt · https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidViewHolder.android.kt                                 |
| PointerInteropFilter / RequestDisallowInterceptTouchEvent | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/input/pointer/PointerInteropFilter.android.kt                                                                                                                                                                                  |
| shareWithSiblings KDoc                                    | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerEvent.kt                                                                                                                                                                                                   |
| DragGestureDetector / AnchoredDraggable                   | https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/DragGestureDetector.kt · https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/AnchoredDraggable.kt |
| ModalBottomSheet / BottomSheet / SheetDefaults            | https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/ModalBottomSheet.kt · .../BottomSheet.kt · .../SheetDefaults.kt                                                                                                                                            |
| NestedScrollModifier                                      | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/nestedscroll/NestedScrollModifier.kt                                                                                                                                                                                      |
| NestedScrollInteropConnection + 官方 API 参考             | https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/NestedScrollInteropConnection.android.kt · https://developer.android.com/reference/kotlin/androidx/compose/ui/platform/rememberNestedScrollInteropConnection.composable                                               |
| AOSP WebView                                              | https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/webkit/WebView.java                                                                                                                                                                                                                               |

## 6. 已落地方案：订阅源调试四个预览（2026-12-01）

`RssPreviewSheet.kt` 的 `RssPreviewWebView` 采用规则 2.1 的方案：`AndroidView` 的 `factory` 内给池化 WebView 挂 `OnTouchListener`，`ACTION_DOWN` 调用 `v.parent?.requestDisallowInterceptTouchEvent(true)`，`ACTION_UP` / `ACTION_CANCEL` 复位 `false`，监听返回 `false` 保留网页自身滚动；归还池时由 `WebViewPool.release()` 统一 `setOnTouchListener(null)`（`WebViewPool.kt:235`），面板侧无需重复清理。

效果：sheet 手势保持默认开启，拖拽手柄可正常上下拖动（展开 / 收起 / 关闭），而网页区域滑动只滚网页、不带动 sheet。适用边界：`enableContentScroll = false`，sheet 内容只有 WebView 与加载态 Text / ProgressIndicator，无 Compose nestedScroll 来源；若内容加入 `verticalScroll` / `LazyColumn`，需回到规范 §2.3 重新评估。此前"关闭整块 sheet 手势 + 拖动条改点击关闭"的方案已废弃——它牺牲了手柄拖动能力。

补充（2026-12-31，模拟器实测）：仅保留手势还不够，**内容高度必须在打开动画期间保持稳定**。最初加载态用 200dp 占位、加载完成后 WebView 变为 0.82 屏高，锚点突变使 Material3 1.4.0 内部 `AnchoredDraggableState.currentValue` 停在 `Hidden`（`anchoredDrag` 只在 offset 距最近锚点 0.5px 内才写入 `currentValue`），`anchoredDraggable(enabled = gesturesEnabled && currentValue != Hidden)` 因此禁用整块拖动，拖动条和标题区上下拖都无反应；点一下拖动条会走 `show()` 动画到新锚点，之后拖拽才恢复。修复方式是让加载/失败态占位与 WebView 同高（`RssPreviewSheet` 的 `previewHeight`），使锚点从第一帧就固定。

## 7. 升级复核点

BOM 升级后重查三处：① `AndroidViewHolder.requestDisallowInterceptTouchEvent` 是否仍转发；② `BottomSheet.kt` 的 `Surface` modifier 链是否仍是 `nestedScroll + anchoredDraggable`；③ `SheetDefaults.kt` 的 connection 是否仍直接 `dispatchRawDelta`。任一变化需同步更新本文与规范文件。
