# Compose 弹窗触摸拦截核实（Compose UI 1.12.x / Material3 1.4.x）

> 调查日期：2026-12-01。一手来源仅用 AndroidX 官方源码（androidx/androidx `androidx-main`，与 BOM 2026.08.00 同代；`BottomSheet.kt` 文件头 `Copyright 2026`、API 文档 `Last updated 2026-08-12 UTC`）、AOSP 源码、Android Developers 官方 API 参考。
> 场景：`RssPreviewSheet.kt` 用 `AndroidView` 把池化 WebView 放进 M3 `ModalBottomSheet`，手指在网页上滑动时 sheet 跟手。拟在 WebView 上挂 `OnTouchListener`，`ACTION_DOWN` 调用 `view.parent?.requestDisallowInterceptTouchEvent(true)`，UP/CANCEL 复位，返回 `false`。

## 结论速览

| 问题 | 结论 |
| --- | --- |
| Q1 `AndroidComposeView` 是否重写 `requestDisallowInterceptTouchEvent` 并把标记传给 pointerInput？ | **不生效（该路径不存在）**。它不重写该方法；`PointerInputEventProcessor.process` 也没有 disallow 参数。真正的转发发生在 **`AndroidView` 创建的 `AndroidViewHolder`**（WebView 的直接父 View）：它重写该方法，把标记经 `RequestDisallowInterceptTouchEvent` 句柄写进 `PointerInteropFilter.disallowIntercept`，再由 `PointerInteropFilter` 在 `Initial`/`Main` pass 消费事件来抑制祖先节点。所以**原方案在 WebView 场景仍然生效，但原因是 AndroidViewHolder 而非 AndroidComposeView**。 |
| Q2 M3 `ModalBottomSheet` 的拖拽实现 | **不是 `Modifier.draggable`，也不是显式 `pointerInput`**。在共享实现 `BottomSheet.kt` 的 **`Surface` 节点**上挂 `Modifier.nestedScroll(ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection(...))` + `.draggableAnchors(...)` + `.anchoredDraggable(...)`。drag handle 只有 `.clickable`。 |
| 子 View 的 disallow intercept 能否阻止 sheet 跟手？ | **条件生效**：对 `anchoredDraggable` 拖拽路径，**能**阻止（已消费的 MOVE 使 slop 检测返回 `null`）。对 `nestedScroll` 路径，**本 WebView 场景通常没有 delta**（AOSP `WebView` 未实现 `NestedScrollingChild`，`Modifier.nestedScroll` 自身也不监听 pointer），因此整体倾向生效；但若换成 Compose 可滚动子组件，nestedScroll 会绕过 pointer 消费继续移动 sheet。 |
| `NestedScrollInteropConnection` 是否有帮助？ | **无帮助，方向相反**。官方 KDoc：它桥接的是「实现 `NestedScrollingParent3` 的 **View 父** + **Compose 子**」（如 ComposeView 嵌在 CoordinatorLayout 里），本场景是「View 子（WebView）在 Compose 父里」。它反而可能把 WebView 的滚动接到 sheet 的 nestedScroll 链上，让 sheet 更容易跟随，不是阻止。 |

---

## 1. `AndroidComposeView` 不重写 `requestDisallowInterceptTouchEvent`

### 1.1 实际代码方向：向外通知父 View，而非向内接收

来源：[AndroidComposeView.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt)

```kotlin
override fun dispatchTouchEvent(motionEvent: MotionEvent): Boolean {
    ...
    val processResult = handleMotionEvent(motionEvent)
    if (processResult.anyMovementConsumed) {
        parent.requestDisallowInterceptTouchEvent(true)
    }
    ...
}
```

该文件可见范围内**没有** `override fun requestDisallowInterceptTouchEvent(...)`；全文件检索只命中上面这一处对 `parent` 的调用。`ViewGroup.requestDisallowInterceptTouchEvent` 的默认实现只影响 **AndroidComposeView 的父 View 是否拦截**，不会改变 Compose 内部 pointer input 节点的分发。

### 1.2 `PointerInputEventProcessor` 也没有 disallow 参数

来源：[PointerInputEventProcessor.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerInputEventProcessor.kt)

```kotlin
fun process(
    pointerEvent: PointerInputEvent,
    positionCalculator: PositionCalculator,
    isInBounds: Boolean = true,
): ProcessResult
```

文件内没有 `isDisallowIntercept` / `disallowIntercept`，也没有 `sharePointerInputWithSiblings` 检查；唯一的提前退出是 `isProcessing` 重入保护。

### 1.3 真正的转发链：`AndroidViewHolder`

`AndroidView` 把 WebView 放进 `AndroidViewHolder`（一个 `ViewGroup`）：[AndroidView.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidView.android.kt) 中 `ViewFactoryHolder : AndroidViewHolder(...)`；[AndroidViewHolder.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidViewHolder.android.kt) 的 `init { addView(view) }` 使 **WebView 的 `parent` 就是 `AndroidViewHolder`**。

```kotlin
internal open class AndroidViewHolder(...) : ViewGroup(context), NestedScrollingParent3, ... {
    internal var onRequestDisallowInterceptTouchEvent: ((Boolean) -> Unit)? = null

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        onRequestDisallowInterceptTouchEvent?.invoke(disallowIntercept)
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    val layoutNode: LayoutNode = run {
        val coreModifier =
            Modifier.nestedScroll(NoOpScrollConnection, dispatcher)
                .semantics(true) {}
                .pointerInteropFilter(this)     // ← 建立桥接
                .drawBehind { ... }
        layoutNode.modifier = modifier.then(coreModifier)
        ...
    }
}
```

来源：[PointerInteropFilter.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/input/pointer/PointerInteropFilter.android.kt)

```kotlin
public class RequestDisallowInterceptTouchEvent : (Boolean) -> Unit {
    internal var pointerInteropFilter: PointerInteropFilter? = null
    public override fun invoke(disallowIntercept: Boolean) {
        pointerInteropFilter?.disallowIntercept = disallowIntercept
    }
}

internal fun Modifier.pointerInteropFilter(view: AndroidViewHolder): Modifier {
    val filter = PointerInteropFilter()
    filter.onTouchEvent = { motionEvent ->
        when (motionEvent.actionMasked) {
            ACTION_DOWN, ACTION_POINTER_DOWN, ACTION_MOVE, ACTION_UP, ACTION_POINTER_UP,
            ACTION_OUTSIDE, ACTION_CANCEL -> view.dispatchTouchEvent(motionEvent)
            ...
        }
    }
    val requestDisallowInterceptTouchEvent = RequestDisallowInterceptTouchEvent()
    filter.requestDisallowInterceptTouchEvent = requestDisallowInterceptTouchEvent
    view.onRequestDisallowInterceptTouchEvent = requestDisallowInterceptTouchEvent
    return this.then(filter)
}
```

**完整链路**：WebView.OnTouchListener → `webView.parent`（AndroidViewHolder）`.requestDisallowInterceptTouchEvent(true)` → `onRequestDisallowInterceptTouchEvent(true)` → `RequestDisallowInterceptTouchEvent.invoke(true)` → `PointerInteropFilter.disallowIntercept = true`。

### 1.4 `PointerInteropFilter` 如何抑制祖先 pointerInput 节点

同一来源，`PointerInteropFilter.onPointerEvent`：

```kotlin
val dispatchDuringInitialTunnel =
    disallowIntercept ||
        isPanStartOrEnd ||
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

`dispatchToView` 还设置：

```kotlin
pointerEvent.internalPointerEvent?.suppressMovementConsumption = !disallowIntercept
```

`reset()` 在 UP/PAN_END 时把 `disallowIntercept` 复位为 `false`（与 OnTouchListener 的 UP/CANCEL 复位一致，重复复位无害）。

### 1.5 例外：`sharePointerInputWithSiblings` / `shareWithSiblings`

- `PointerInteropFilterNode` 重写 `sharePointerInputWithSiblings()` 返回 `filter.pointerInputFilter.shareWithSiblings`，而 `PointerInteropFilter` 内部的 `shareWithSiblings get() = true`（[PointerInteropFilter.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/input/pointer/PointerInteropFilter.android.kt)）。
- 官方 KDoc（[PointerEvent.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerEvent.kt)）：

```kotlin
/**
 * If `false`, then this [PointerInputFilter] will not allow siblings under it to respond to
 * events. If `true`, this will have the first chance to respond and the next sibling under will
 * then get a chance to respond as well. This trigger acts at the Layout level, ...
 */
public open val shareWithSiblings: Boolean get() = false
```

含义：AndroidView interop 节点在 Layout 层级与兄弟节点**共享**事件（它先拿第一次机会，其他兄弟随后仍有机会）。这是「View 仍能收到被兄弟消费的事件」方向的例外，**不会反向帮助 sheet 抢回事件**。

---

## 2. Material3 `ModalBottomSheet` 的拖拽实现

### 2.1 手势挂在 `BottomSheet.kt` 的 `Surface` 上

来源：[ModalBottomSheet.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/ModalBottomSheet.kt) 只把参数传给共享实现：

```kotlin
public fun ModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(initialValue = Hidden),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    sheetGesturesEnabled: Boolean = true,
    ...
) {
    BottomSheet(
        modifier = modifier.align(TopCenter).consumeWindowInsets(sheetWindowInsets),
        state = sheetState,
        gesturesEnabled = sheetGesturesEnabled,
        ...
    )
}
```

来源：[BottomSheet.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/BottomSheet.kt)（约 280 行起）：

```kotlin
Surface(
    modifier = modifier
        .widthIn(max = maxWidth)
        .fillMaxWidth()
        .then(
            if (gesturesEnabled) Modifier.nestedScroll(
                remember(state) {
                    ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection(
                        sheetState = state,
                        orientation = Orientation.Vertical,
                        flingBehavior = modalBottomSheetFlingBehavior,
                    )
                }
            ) else Modifier
        )
        .draggableAnchors(state.anchoredDraggableState, Orientation.Vertical) { sheetSize, constraints -> ... }
        .anchoredDraggable(
            state = state.anchoredDraggableState,
            orientation = Orientation.Vertical,
            enabled = gesturesEnabled && state.currentValue != Hidden,
            flingBehavior = modalBottomSheetFlingBehavior,
        )
        .semantics { paneTitle = bottomSheetPaneTitle; traversalIndex = 0f }
        .sheetPredictiveBackScaling(state, predictiveBackProgress)
        .verticalScaleUp(state),
    ...
) {
    Column(...) {
        if (dragHandle != null) {
            DragHandleWithTooltip(
                modifier = Modifier.clickable { ... }.semantics(mergeDescendants = true) { ... },
                content = dragHandle,
            )
        }
        content()
    }
}
```

- 拖拽手势实现 = **`anchoredDraggable`（内部 `AnchoredDraggableNode : DragGestureNode`）**，不是普通 `Modifier.draggable`，也没有显式 `pointerInput`。
- `nestedScroll` 与 `anchoredDraggable` 都挂在同一个 **`Surface` 节点**；内容 `Column` 只有 padding/scaling，没有手势 modifier。drag handle 的 `.clickable` 是无条件添加的（`gesturesEnabled` 只控制其 semantics action）。

[AnchoredDraggable.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/AnchoredDraggable.kt)：

```kotlin
private class AnchoredDraggableNode(...) : DragGestureNode(
    canDrag = AlwaysDrag,
    enabled = enabled,
    interactionSource = interactionSource,
    orientation = orientation,
)
```

### 2.2 已消费事件如何阻止 `anchoredDraggable` 起拖

来源：[DragGestureDetector.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/DragGestureDetector.kt)：

```kotlin
awaitEachGesture {
    val initialDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    ...
}
```

`requireUnconsumed = false` 意味着 **DOWN 被消费本身不妨碍它拿到 DOWN**；但随后的 slop 检测会检查每个 MOVE：

```kotlin
internal suspend inline fun AwaitPointerEventScope.awaitPointerSlopOrCancellation(...) {
    while (true) {
        val event = awaitPointerEvent()
        val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
        if (dragEvent.isConsumed) {
            return null
        }
        ...
        awaitPointerEvent(PointerEventPass.Final)
        if (dragEvent.isConsumed) {
            return null
        }
    }
}
```

`PointerInteropFilter.disallowIntercept = true` 时在 `Main` pass 消费 MOVE，而 `Main` pass 顺序是叶子（AndroidView interop）→ 祖先（sheet `Surface`），因此 `anchoredDraggable` 的 slop 检测看到 `isConsumed == true` → 返回 `null` → **不调用 `onDragStart`**，sheet 不跟手。

---

## 3. nestedScroll 旁路：为什么不是 100% 可靠

### 3.1 sheet 的 NestedScrollConnection 直接移动 sheet

来源：[SheetDefaults.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/SheetDefaults.kt)：

```kotlin
internal fun ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection(
    sheetState: SheetState,
    orientation: Orientation,
    flingBehavior: FlingBehavior,
): NestedScrollConnection = object : NestedScrollConnection {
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
    // onPreFling / onPostFling 走 sheetState.anchoredDrag(flingBehavior, toFling)
}
```

这条路径直接 `dispatchRawDelta(delta)` 改 sheet offset，**完全不读 `PointerInputChange.isConsumed`**。注意 `Modifier.nestedScroll` 的添加条件只有 `gesturesEnabled`，而 `anchoredDraggable` 额外要求 `currentValue != Hidden`。

### 3.2 但 WebView 场景通常没有 nested scroll delta

- `AndroidViewHolder` 确实是 `NestedScrollingParent3`，并把 View 侧 nested scroll 接到 Compose 的 `dispatcher`：

```kotlin
override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray, type: Int) {
    ...
    val consumedByParent = dispatcher.dispatchPreScroll(
        available = Offset(dx.toComposeOffset(), dy.toComposeOffset()),
        source = toNestedScrollSource(type),
    )
    consumed[0] = composeToViewOffset(consumedByParent.x)
    consumed[1] = composeToViewOffset(consumedByParent.y)
}
```

- 但 AOSP [WebView.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/webkit/WebView.java) 的类声明只有：

```java
public class WebView extends AbsoluteLayout
        implements ViewTreeObserver.OnGlobalFocusChangeListener,
        ViewGroup.OnHierarchyChangeListener, ViewDebug.HierarchyHandler {
```

没有 `NestedScrollingChild` / `NestedScrollingChild3`，也没有 `NestedScrollingChildHelper` / `startNestedScroll`。因此常规框架路径下 WebView 不向 `AndroidViewHolder` 派发 nested scroll delta。
- [NestedScrollModifier.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/nestedscroll/NestedScrollModifier.kt) 中 `Modifier.nestedScroll` 只把 `NestedScrollConnection`/`NestedScrollDispatcher` 接进 modifier node 链，**不包含任何 `onPointerEvent` / `awaitPointerEvent` / `PointerEventPass` 代码**，不会自己把原始拖拽转成 delta；delta 由 scrollable 子组件显式派发。

**结论**：WebView 内嵌场景中，disallow intercept 原方案**基本可行**；但如果 sheet 内容里存在 Compose 的 `verticalScroll` / `LazyColumn` 等可滚动组件，它们的 nestedScroll 仍会让 sheet 跟随——此时 pointer 消费帮不上忙。

---

## 4. `NestedScrollInteropConnection` 不适用

一手来源：[NestedScrollInteropConnection.android.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/NestedScrollInteropConnection.android.kt)

```kotlin
/**
 * Adapts nested scroll from View to Compose. This class is used by [ComposeView] to bridge nested
 * scrolling across View and Compose. It acts as both:
 * 1) [androidx.core.view.NestedScrollingChild3] by using an instance of
 *    [NestedScrollingChildHelper] to dispatch scroll deltas up to a consuming parent on the view
 *    side.
 * 2) ... receive deltas from dispatching children on the Compose side.
 */
```

官方 API 参考（[rememberNestedScrollInteropConnection](https://developer.android.com/reference/kotlin/androidx/compose/ui/platform/rememberNestedScrollInteropConnection.composable)，Last updated 2026-08-12 UTC）：

> Create and remember the `NestedScrollConnection` that enables Nested Scroll Interop between a **View parent that implements `androidx.core.view.NestedScrollingParent3`** and a **Compose child** ... `@param hostView` The View that hosts the compose scrollable, this is usually a **ComposeView**.

方向是「View 父 + Compose 子」；本场景是「View 子（WebView）+ Compose 父（sheet）」，`hostView` 也不是 ComposeView。它**不能**阻止 sheet 跟随；相反它正是把滚动从一侧接到另一侧的胶水，用在本场景只会更容易让 sheet 随网页滚动展开/收起。

---

## 5. 建议方案（按可靠性排序）

1. **最稳妥：禁用 sheet 手势。** `ModalBottomSheet` 有公开参数 `sheetGesturesEnabled: Boolean = true`（[ModalBottomSheet.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/ModalBottomSheet.kt)）。传 `false` 后，`BottomSheet.kt` 中 `nestedScroll` 不添加、`anchoredDraggable` 禁用，**两条让 sheet 跟手的路径同时断开**。drag handle 的 `.clickable` 仍在，用户仍可点击拖动条切换展开/收起；scrim 点击与返回键关闭由 `properties` 控制，不受影响。当前 [AppModalBottomSheet.kt](../../app/src/main/java/io/legado/app/ui/widget/components/modalBottomSheet/AppModalBottomSheet.kt) 未暴露该参数，需加一个透传参数或为预览单独直接调用 `ModalBottomSheet`。

2. **保留原 OnTouchListener（本场景可行），但注意调用对象。** `view.parent` 是 `AndroidViewHolder`，不是 `AndroidComposeView`；必须在 `ACTION_DOWN` 同步调用才能在下一次 MOVE 的 `Main` pass 生效；返回 `false` 让 WebView 自己处理滚动是正确的。可额外设置 `webView.isNestedScrollingEnabled = false` 作为防御（归还池前恢复原值），避免某些 WebView 实现/页面绕过走 nested scroll。若内容里出现 Compose 可滚动组件，此方案不足以挡住 nestedScroll 路径。

3. **不要用 `NestedScrollInteropConnection`**：方向相反且会把滚动接进 sheet。

---

## 6. 来源清单

- AndroidComposeView.android.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt
- PointerInputEventProcessor.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerInputEventProcessor.kt
- AndroidView.android.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidView.android.kt
- AndroidViewHolder.android.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/viewinterop/AndroidViewHolder.android.kt
- PointerInteropFilter.android.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/input/pointer/PointerInteropFilter.android.kt
- PointerEvent.kt（`shareWithSiblings` KDoc）— https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerEvent.kt
- AnchoredDraggable.kt / DragGestureDetector.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/
- ModalBottomSheet.kt / BottomSheet.kt / SheetDefaults.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/
- NestedScrollModifier.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/nestedscroll/NestedScrollModifier.kt
- NestedScrollInteropConnection.android.kt — https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/NestedScrollInteropConnection.android.kt
- 官方 API 参考 — https://developer.android.com/reference/kotlin/androidx/compose/ui/platform/rememberNestedScrollInteropConnection.composable
- AOSP WebView.java — https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/webkit/WebView.java
