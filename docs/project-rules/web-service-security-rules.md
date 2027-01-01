# 内嵌 Web 服务安全规范

> 改 App 内的 NanoHTTPD / NanoWSD 路由、鉴权、监听或文件传输前必读。不适用于 App 作为客户端连接远端 WebDAV；该客户端位于 [`lib/webdav/`](../../app/src/main/java/io/legado/app/lib/webdav/)。

- **服务暴露是显式的。** [`WebService`](../../app/src/main/java/io/legado/app/service/WebService.kt) 管理 HTTP 端口及配对的 WebSocket 端口（HTTP + 1）。改端口要同时核对范围、冲突、启动失败、停止释放及客户端地址；遵守系统的本地网络权限，不顺带扩大监听面。局域网和 CORS 都不是身份认证。
- **路由与鉴权一起改。** 新增或改名的读写用户数据 API 同步维护 [`HttpServer`](../../app/src/main/java/io/legado/app/web/HttpServer.kt) 的受保护路由登记，覆盖支持的 HTTP 方法和路由别名。在认证启用时必须先检查凭据再访问数据或执行副作用；WebSocket 在 [`WebSocketServer`](../../app/src/main/java/io/legado/app/web/WebSocketServer.kt) 的握手阶段判定。静态资源与业务 API 明确区分；不扩大免鉴权范围。
- **不记录凭据，不信任上传。** 不将 token、Authorization、Cookie、带凭据的查询串或备份内容写入日志或返回给客户端。上传约束大小和类型，路径及归档处理按[文件 IO 规范](file-io-rules.md)；检查失败时返回可理解、无敏感细节的错误，不能先写入再检查权限或参数。
- **验收包含拒绝路径。** 按[三层 E2E 规范](e2e-testing-rules.md)验证服务端、网页和 App；涉及鉴权时在启用状态下验证有效凭据与缺失/无效凭据的结果，确认被拒绝时不读取或写入测试数据。涉及监听时验证停止后服务不可访问。验证使用测试配置与测试数据。
