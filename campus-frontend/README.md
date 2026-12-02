# Campus 前端

React 与 TypeScript 实现任务广场、发单、抢单与履约、钱包、信用和通知页面。

- [页面](src/pages) 和 [共享组件](src/components) 对应用户操作与界面。
- [API 客户端](src/api.ts) 管理 HTTP 请求、认证令牌和业务错误。
- [抢单请求状态](src/grabRequests.ts) 处理请求 ID 和结果恢复。
- [WebSocket 客户端](src/ws.ts) 接收提醒，站内消息可从 API 重新读取。

本地从前端目录运行 `npm ci`、`npm test` 和 `npm run build`。完整运行方式见 [项目首页](../README.md)。
