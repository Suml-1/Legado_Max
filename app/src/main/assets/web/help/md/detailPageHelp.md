# 详情页管理帮助

「我的 → 主题设置 → 界面管理 → 详情页管理」用于自定义书籍详情页的界面。
默认使用原生（组件）布局，内置多个 HTML 风格模板（动漫风 / 报纸风 / 杂志风 / 霓虹风），
也可新建 HTML 模板：**用 HTML/CSS/JS 代码自定义整页界面与布局**，书籍数据以变量注入可调用。
切换后所有已打开的书籍详情页立即生效。

---

## 两种模板类型

| 类型 | 说明 |
|------|------|
| 组件模板 | 系统的原生界面（「默认」即重构后的默认详情页），按信息项显隐/顺序与字号调整 |
| HTML 模板 | 一段完整的 HTML 文档（含内联 CSS/JS），由 WebView 整页渲染，可自定义任意 UI 与布局 |

内置模板不可删除、不可改名，可通过「复制」生成可编辑的副本；用户模板可编辑、复制、删除。

## 内置模板

| 模板 | 类型 | 说明 |
|------|------|------|
| 默认 | 组件 | 与默认界面完全一致，全部信息项可见 |
| 动漫风 | HTML | 粉紫渐变、圆角卡片、漫画对话框简介、悬浮胶囊按钮 |
| 报纸风 | HTML | 米黄纸张、衬线报头、双栏档案、首字下沉正文 |
| 杂志风 | HTML | 大字刊头、封面主角区、编号信息网格、引语卡片 |
| 霓虹风 | HTML | 暗色背景、霓虹描边发光、终端窗口简介 |

## 管理操作

- **应用**：卡片上直接点「应用」，详情页实时切换。
- **预览**：卡片上的「预览」按钮以当前模板打开一本书的详情页预览（取书架最近阅读的书，书架为空时用示例书），不会改变已应用的模板。
- **新建**：底部「新建」选择底稿——选「空白模板」得到基础 HTML 骨架；选某个 HTML 模板进入编辑器并预填其代码；选组件模板则沿用组件编辑（显隐/调序/字号）。
- **编辑**：HTML 模板进入代码编辑器（模板名称 + HTML 代码）；组件模板进入信息项与字号编辑对话框。
- **复制**：以现有模板为底稿另存一份用户模板（复制内置 HTML 模板时会把内置代码复制到副本，可自由修改）。
- **导出**：卡片「更多」菜单 →「导出」，把模板（含完整 HTML 文档）另存为 JSON 文件。
- **分享**：卡片「更多」菜单 →「分享」，把模板 JSON 文本经系统分享发出（无分享目标时复制到剪贴板）。
- **导入**：右上角「更多」菜单 →「导入」，选择模板 JSON 文件；兼容单模板、模板数组与管理页持久化格式，导入条目一律转为用户模板（重新分配 id，与现有模板重名时自动追加序号）。
- **删除**：仅用户模板可删；长按卡片可进入多选批量删除。删除正在使用的模板时，详情页自动回退到「默认」模板。
- 重名模板会被拦截，保存前请改用不同名称。

---

## HTML 模板编写指南

模板是一份完整的 HTML 文档，可以在其中写任意 CSS 与 JS。渲染时宿主会自动注入以下能力。

### 1. 数据：`window.bookData` 与 `{{占位符}}`

初始化时 `window.bookData` 即为当前书籍的数据对象（`<head>` 内脚本执行前已注入，body 脚本可直接读取），同时模板里的
`{{key}}` 会被替换为对应字段的纯文本（一律 HTML 转义，因此 `{{introHtml}}` 得到的是转义文本；需要原始 HTML 时在 JS 中读取 `bookData.introHtml`），适合写静态骨架。

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | 字符串 | 书名 |
| `author` | 字符串 | 作者 |
| `originalName` | 字符串 | 原名（预留，当前为空串） |
| `intro` | 字符串 | 简介纯文本（三种标记格式均已转为纯文本，可直接显示） |
| `introType` | 字符串 | 简介格式：`text` / `usehtml` / `md` / `useweb` |
| `introHtml` | 字符串 | `<usehtml>` 简介去掉标记后的 HTML，模板可用 `innerHTML` 直接渲染 |
| `introWebHtml` | 字符串 | `<useweb>` 简介经 jsLib 包装后的完整 HTML，模板用 `<iframe srcdoc>` 渲染 |
| `kinds` | 数组 | 分类标签条内容 |
| `latestChapter` | 字符串 | 最新章节标题 |
| `durChapterTitle` | 字符串 | 当前阅读章节标题（未读为空） |
| `durChapterIndex` | 数字 | 当前阅读章节序号 |
| `totalChapters` | 数字/null | 目录章节数（目录尚未加载时为 null） |
| `groupName` | 字符串 | 分组名 |
| `tags` | 数组 | 自定义标签 |
| `readRecordText` | 字符串 | 阅读时长摘要文案 |
| `showAuthorWorks` | 布尔 | 是否显示「作者其他作品」区（设置开关 + 非本地书 + 作者非空） |
| `authorWorks` | 数组 | 作者其他作品列表（`name`/`author`/`coverUrl`/`intro`/`bookUrl`/`origin`/`originName`/`latestChapterTitle`） |
| `authorWorksState` | 字符串 | 作者其他作品加载状态：`idle`/`loading`/`success`/`empty`/`error` |
| `inBookshelf` | 布尔 | 是否已加入书架 |
| `isLocal` / `isAudio` / `isVideo` / `isImage` | 布尔 | 书籍类型 |
| `bookUrl` / `tocUrl` | 字符串 | 书籍地址 / 目录地址 |
| `sourceName` | 字符串 | 书源名 |
| `coverUrl` | 字符串 | 远程封面地址 |
| `coverPath` | 字符串 | 封面本地缓存文件绝对路径，用于 `img.src = 'file://' + coverPath` 离线显示 |
| `variable` / `customVariable` | 字符串 | 书籍变量 / 自定义变量 |
| `isNight` | 布尔 | 当前是否夜间模式 |

数据变化（刷新、加入书架、改分组/标签/换封面等）后，宿主会先更新 `window.bookData`，再调用
`window.onBookDataChanged(newData)`（如模板定义了该函数，回调内抛错不影响数据落地），可在此重新渲染局部或整页。

### 2. 交互：`AppBookInfo` JS 桥

模板中的按钮/元素可调用下列方法触发与原生界面一致的行为：

| 方法 | 作用 |
|------|------|
| `AppBookInfo.startRead()` | 开始/继续阅读 |
| `AppBookInfo.toggleShelf()` | 加入/移出书架 |
| `AppBookInfo.changeSource()` | 换源 |
| `AppBookInfo.openSourceEdit()` | 点击来源信息行时调用，跳转书源编辑页（本地书忽略、书源缺失时提示） |
| `AppBookInfo.openToc()` | 打开目录 |
| `AppBookInfo.changeGroup()` | 设置分组 |
| `AppBookInfo.setTag()` | 设置标签 |
| `AppBookInfo.openReadRecord()` | 查看阅读记录 |
| `AppBookInfo.searchName()` | 按书名搜索 |
| `AppBookInfo.searchAuthor()` | 按作者搜索 |
| `AppBookInfo.changeCover()` | 更换封面 |
| `AppBookInfo.showCover()` | 查看封面大图 |
| `AppBookInfo.refresh()` | 刷新书籍信息 |
| `AppBookInfo.searchAuthorWorks()` | 搜索作者其他作品（结果经 `onBookDataChanged` 更新 `authorWorks`） |
| `AppBookInfo.openAuthorWork(index)` | 打开 `bookData.authorWorks[index]` 对应书籍的详情页 |
| `AppBookInfo.longPressAuthorWork(index)` | 长按 `bookData.authorWorks[index]` 对应条目时调用，弹出书籍详细信息底部弹窗（与组件模板长按一致） |
| `AppBookInfo.openMenu()` | 弹出原生顶部菜单（分享/编辑/缓存等） |
| `AppBookInfo.onButtonClick(name, click)` | 转发书源自定义按钮回调 |
| `AppBookInfo.toast(msg)` | 显示系统 Toast |

示例：`<button onclick="AppBookInfo.startRead()">开始阅读</button>`

### 2.5 简介的三种格式

- 纯文本 / `<md>`：直接显示 `bookData.intro`；
- `<usehtml>`：把 `bookData.introHtml` 写入简介容器的 `innerHTML`（记得为容器加 `.intro` 的富文本样式，`img{max-width:100%}`）；
- `<useweb>`：用 `<iframe>` 的 `srcdoc` 承载 `bookData.introWebHtml`，脚本可访问 `cache`/`source`/`java` 桥（与原生简介一致）；iframe 加载后可据内容高度自适应。

参考内置模板（动漫风等）的 `renderIntro` 实现。

### 2.6 简介按钮自动转换

书源简介里常见 `<button>名称@onclick:回调()</button>` 写法（如哔哩哔哩书源的「查看评论」）。组件模板会把它渲染成带底色的可点击按钮；HTML 模板中宿主也会自动处理——装配时注入一段与模板解耦的脚本，把简介里含 `@onclick:` 的 `<button>` 元素替换为样式化按钮（底色取主题变量 `--app-accent`，按明度自动黑/白文字），点击经 `AppBookInfo.onButtonClick(名称, 回调)` 走书源回调，与组件模板行为一致。模板无需为此写任何代码；模板自定义的普通 `<button>`（文本不含 `@onclick:`）不受影响。

### 3. 主题色：CSS 变量

文档中可直接使用宿主主题色（在详情页装配时取值；日夜主题切换后重新进入页面即更新）：

```css
body { background: var(--app-background); color: var(--app-text); }
```

可用变量：`--app-primary`、`--app-accent`、`--app-background`、
`--app-surface`、`--app-text`、`--app-text-secondary`。
风格化模板（动漫/报纸等）也可以完全使用自己的配色而忽略这些变量。

### 4. 最小示例

```html
<!DOCTYPE html>
<html><head><meta charset="utf-8">
<style>body{margin:16px;background:var(--app-background);color:var(--app-text)}</style>
</head><body>
  <img id="cover" width="110">
  <h2>{{name}}</h2>
  <p>{{author}}</p>
  <div id="intro"></div>
  <button onclick="AppBookInfo.startRead()">阅读</button>
  <script>
    var b = window.bookData;
    if (b.coverPath) document.getElementById('cover').src = 'file://' + b.coverPath;
    document.getElementById('intro').textContent = b.intro;
    window.onBookDataChanged = function (d) { /* 数据更新后重绘 */ };
  </script>
</body></html>
```

提示：模板渲染异常（装配失败、主文档加载失败、WebView 渲染进程崩溃）或 HTML 为空时，详情页会回退到「默认」模板并给出提示（仅影响当次显示，不改动激活配置）。
顶部标题栏由系统保留（菜单、返回等仍然可用），模板负责标题栏以下整页区域。
