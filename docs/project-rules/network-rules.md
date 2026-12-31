# 网络请求规范

> 改书源、漫画下载或通用 HTTP 请求的选型、超时、重试、响应处理前必读。

- **从现有客户端接入。** [`HttpHelper`](../../app/src/main/java/io/legado/app/help/http/HttpHelper.kt) 的共享 OkHttp 客户端按设置及加载结果添加 Cronet 拦截器；[`CronetInterceptor`](../../app/src/main/java/io/legado/app/lib/cronet/CronetInterceptor.kt) 有 OkHttp 回退。改链路前先确认是否涉及书源代理、Cookie、重定向或漫画限流；不要直接新建客户端把这些行为绕开。改 Cookie 作用域时另读[设计说明](../architecture/cookie-management-design.md)。
- **超时和重试是同一个预算。** 修改默认值前先核对 `connect/read/write/call`、调用方超时、引擎回退和现有 retry。业务重试必须有上限且响应取消；不能把取消或所有非 2xx 都当作瞬时错误。写入、上传等请求可能已经在服务器生效，未经明确的幂等契约和可重放请求体，不增加跨引擎回放或业务重试。
- **持有响应的一方负责关闭。** [`Call.await()`](../../app/src/main/java/io/legado/app/help/http/OkHttpUtils.kt) 把协程取消接到 `Call.cancel()`，不替调用方关闭交付的响应。每个被丢弃的响应（含重试和提前返回）也要关闭。阻塞读体和大响应解析不得放在主线程，大文件流式处理，不为读取响应绕开取消路径。
- **兼容不是关闭安全检查。** 不为新场景默认放宽 TLS/主机名校验；不把 Cookie、Authorization、代理密码、完整签名 URL 或请求体写进普通日志或对外报告。跨源重定向时明确哪些头允许转发。

**验收：** 按改动面覆盖适用的 OkHttp / Cronet 成功与回退、超时/取消、响应关闭、代理/Cookie 和重定向；若变更了写请求，补证据说明不会重复产生副作用。用可控服务或测试数据，不依赖真实书源可达性。
