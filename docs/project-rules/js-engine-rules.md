# 书源 JS 执行规范

> 改书源规则求值、单文件 JS 书源、宿主桥接或 Rhino 模块前必读。下列是新改动的审查要求，不代表历史入口全部采用同一个超时或错误契约。

## 执行与取消

- 沿现有入口接入：声明式规则走 [`model/analyzeRule/`](../../app/src/main/java/io/legado/app/model/analyzeRule/)，单文件书源走 [`JsSourceEngine`](../../app/src/main/java/io/legado/app/model/jsSource/JsSourceEngine.kt)。不要在主线程直接求值或执行阻塞桥接。
- 执行链保留调用方 `Job`，由业务入口设定超时预算；使用 [`RhinoCompiledScript`](../../modules/rhino/src/main/java/com/script/rhino/RhinoCompiledScript.kt) 的受控执行路径。Rhino 的指令检查能观察协程取消，不会替阻塞的宿主 IO 加超时；网络/文件桥接要单独处理等待和取消。同步桥需要去掉调度器时沿用 [`withoutScriptDispatcher`](../../app/src/main/java/io/legado/app/model/jsSource/JsSourceCoroutineContext.kt)，不要连同 `Job` 和策略元素一起丢掉。
- 不跨线程共享正在执行的 `RhinoContext`、本次绑定或可变脚本 scope；如需缓存，复用现有的编译缓存或按书源管理的共享父作用域，而不是把本次请求变量提升为全局状态。

## 宿主边界与验收

- 保留 [`RhinoClassShutter`](../../modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt) 和包装策略。新桥接只暴露完成该功能需要的接口；不要直传 Android `Context`、文件句柄、账号凭据或可任意访问宿主对象的入口。
- 语法或运行错误走已有脚本异常路径，保留定位线索（书源、阶段、行号），不记录敏感参数；取消应向上传递，不折叠成空结果、失败重试或普通脚本错误。区分 JS `null` / `undefined` 及真正的执行失败。
- 按影响范围验证正常返回、脚本异常、取消/超时与下一次运行没有串状态；改宿主入口时覆盖允许范围与拒绝路径。改 Rhino 依赖、包名或混淆规则，还要验证 release 下能执行脚本，debug 通过不算替代。
