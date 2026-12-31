# View/Compose 混用：触摸与手势互操作规范

> 适用范围：`AndroidView` / `AndroidViewBinding` 在 Compose 中承载传统 View（WebView、SurfaceView、地图等），且该 View 位于 `ModalBottomSheet` 或 Compose 滚动父容器内的场景。
> 执行方式：人工 Code Review 对照（机器 lint 尚未建立，见 [总纲](./README.md)）。
> 事实基线的一手源码与逐行代码证据见 [Compose触摸分发与ModalBottomSheet手势.md](../../architecture/Compose触摸分发与ModalBottomSheet手势.md)。

## 1. 三条事实基线

1. `AndroidComposeView` **不重写** `ViewGroup.requestDisallowInterceptTouchEvent`，也不把该标记传给 `PointerInputEventProcessor`。它对外的行为是：自身 Compose 树消费移动时调用 `parent.requestDisallowInterceptTouchEvent(true)`。
2. View 侧 disallow 请求进入 Compose 的入口是被包装 View 的**直接父 View** —— `AndroidView` 创建的 `AndroidViewHolder`。它重写该方法并调用 `onRequestDisallowInterceptTouchEvent`，经 `RequestDisallowInterceptTouchEvent` 写入 `PointerInteropFilter.disallowIntercept`。
3. M3 `ModalBottomSheet` 的拖拽由 `BottomSheet.kt` 中 `Surface` 上的 `Modifier.nestedScroll(...)` + `.anchoredDraggable(...)` 实现，**不是** `Modifier.draggable`。

## 2. 强制规则

### 2.1 子 View 要独占手势时，在 DOWN 请求、UP/CANCEL 复位

- `ACTION_DOWN` 调用 `view.parent?.requestDisallowInterceptTouchEvent(true)`；
- `ACTION_UP` / `ACTION_CANCEL` 复位 `false`；
- `OnTouchListener` 返回 `false`，把滚动留给 View 自身。

依据：`disallowIntercept = true` 时 `PointerInteropFilter` 在 `PointerEventPass.Main` 消费 MOVE，`anchoredDraggable` 的 slop 检测见到 `isConsumed` 会放弃起拖。`view.parent` 必须是 `AndroidViewHolder`，对 `AndroidComposeView` 直接调该方法不会进入 Compose 分发链。

### 2.2 disallow intercept 只挡 pointer 路径，不挡 nestedScroll 路径

sheet 的 `ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection` 直接 `anchoredDraggableState.dispatchRawDelta(delta)` 移动 sheet，**不读** `PointerInputChange.isConsumed`。若 sheet 内容含 Compose `verticalScroll` / `LazyColumn` 等可滚动组件，或 View 子级会派发 nested scroll，规则 2.1 不足以保证 sheet 不跟随。

### 2.3 WebView 预览类 sheet：优先保留手势，用 View 侧拦截隔离网页区域

sheet 内容仅为 WebView（或加载态 Text / ProgressIndicator）、**无 Compose `verticalScroll` / `LazyColumn` 等 nestedScroll 来源**时，按规则 2.1 在 WebView 上做 disallow intercept，保持 `sheetGesturesEnabled` 默认 `true`——这样拖拽手柄可正常上下拖动，网页滚动也不会带动 sheet。订阅源调试四个预览即采用此方案，见 `RssPreviewWebView` 的 `AndroidView`。

**sheet 内容高度在开场期间必须稳定**：加载态占位要与最终内容（WebView）同高，避免 `show()` 动画/展开过程中锚点变化——Material3 1.4 的 `anchoredDraggable` 以 `state.currentValue != Hidden` 为启用条件，锚点突变后 `SheetState.currentValue` 可能停在 `Hidden`，整块弹窗的拖拽（含拖动条）会失效，且只能通过调用 `show()` 恢复。订阅源预览的加载/失败占位因此与 WebView 同高（`RssPreviewSheet` 的 `previewHeight`）。

仅当 sheet 内容含不可控的 Compose 可滚动组件（nestedScroll 旁路无法靠 pointer 消费挡住）且不需要拖拽手柄时，才退而关闭手势（`sheetGesturesEnabled = false`，`AppModalBottomSheet` 已透传该参数）；此时须把拖动条改为可点击关闭，避免用户无法收起面板。

### 2.4 `NestedScrollInteropConnection` 只用于 View 父 + Compose 子

禁止用它阻止 sheet 跟随。官方 KDoc：`hostView` 是承载 Compose scrollable 的 View（通常是 `ComposeView`），父级需实现 `NestedScrollingParent3`。本场景方向相反，接入只会让滚动更容易传给 sheet。

### 2.5 排查 sheet 跟手前先确认实际 modifier

不要按 `Modifier.draggable` 的心智模型推理；先读 `BottomSheet.kt` 的 `Surface` modifier 链，区分 pointer 拖拽（`anchoredDraggable`）与 nestedScroll 位移两条独立路径。

## 3. Review 检查点

- [ ] WebView / 自定义 View 放进 `ModalBottomSheet` 时，优先用 View 侧 disallow intercept 保留手势；仅当内容含 Compose 可滚动组件且不需要拖拽手柄时才关闭手势。
- [ ] disallow 请求作用在 `view.parent`（AndroidViewHolder），不是 `AndroidComposeView`。
- [ ] UP/CANCEL 有复位；池化 View 归还前清除注入的 `OnTouchListener` 并恢复被修改的状态。
- [ ] 没有用 `NestedScrollInteropConnection` 试图阻止 sheet 跟随。
