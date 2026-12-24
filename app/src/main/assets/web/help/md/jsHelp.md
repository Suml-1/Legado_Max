# js变量和函数

> 阅读使用[HtmlUnit Rhino 分支（htmlunit-core-js 5.3.0-legado.4）](https://github.com/mgx0227/htmlunit-rhino-fork) 作为JavaScript引擎以便于[调用Java类和方法](https://m.jb51.net/article/92138.htm)，查看[ECMAScript兼容性表格](https://mozilla.github.io/rhino/compat/engines.html)　

> [Rhino运行时](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java/org/mozilla/javascript/ScriptRuntime.java)懒加载导入的Java类和方法（本分支引擎包名为 `org.htmlunit.corejs.javascript`，下表及链接沿用上游 `org/mozilla/javascript` 的类名）

| 构造函数         | 函数                        | 对象                      | 调用类                                                                                                                                       | 简要说明                  |
| ------------ | ------------------------- | ----------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- | --------------------- |
| JavaImporter | importClass importPackage | <br />                  | [ImporterTopLevel](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java/org/mozilla/javascript/ImporterTopLevel.java)         | 导入Java类到JavaScript    |
| <br />       | getClass                  | Packages java javax ... | [NativeJavaTopPackage](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java/org/mozilla/javascript/NativeJavaTopPackage.java) | 默认导入JavaScript中的Java类 |
| JavaAdapter  | <br />                    | <br />                  | [JavaAdapter](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java//org/mozilla/javascript/JavaAdapter.java)                  | 继承Java类               |

> 注意`java`变量指向已经被阅读修改，如果想要调用`java.*`下的包，请使用`Packages.java.*`

> 在书源规则中使用`@js` `<js>` `{{}}`可使用JavaScript调用阅读部分内置的类和方法

> 注意为了安全，阅读会屏蔽部分java类调用，见[RhinoClassShutter](https://github.com/gedoor/legado/blob/master/modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt)　

> 不同的书源规则中支持的调用的Java类和方法可能有所不同

> 注意使用 `const` 声明的变量不支持块级作用域，在循环里使用会出现值不变的问题，请改用 `var` 声明

| 变量名            | 调用类                                                                                                                  |
| -------------- | -------------------------------------------------------------------------------------------------------------------- |
| java           | 当前类                                                                                                                  |
| baseUrl        | 当前url,String                                                                                                         |
| result         | 上一步的结果                                                                                                               |
| book           | [书籍类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/Book.kt)            |
| rssArticle     | [Article类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/RssArticle.kt) |
| chapter        | [章节类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/BookChapter.kt)     |
| source         | [基础书源类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/BaseSource.kt)    |
| cookie         | [cookie操作类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/http/CookieStore.kt)   |
| cache          | [缓存操作类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/CacheManager.kt)           |
| title          | 章节当前标题 String                                                                                                        |
| src            | 请求返回的源码                                                                                                              |
| nextChapterUrl | 下一章节url                                                                                                              |
| isFromBookInfo | 是否为详情页刷新                                                                                                             |

## 当前类对象的可使用的部分方法

函数带有默认值的函数会自动重载，可以不填。

### [RssJsExtensions](https://github.com/Luoyacheng/legado/blob/main/app/src/main/java/io/legado/app/ui/rss/read/RssJsExtensions.kt)独有函数

> 在订阅源`shouldOverrideUrlLoading`规则中使用\
> 被下方`SourceLoginJsExtensions`类包含，也能使用这些函数\
> 订阅添加跳转url拦截, js, 返回true拦截,js变量url,可以通过js打开url\
> url跳转拦截规则不能执行耗时操作

- 调用阅读搜索

```js
* @param key 搜索关键词
* @param searchScope 搜索作用域，为空时调用所以书源搜索
//searchScope作用域,形式为`源名称::源地址`、或者`,`符号隔开的源分组名称
//在书源调用时可写为java.searchBook(key, source)，仅本书源进行搜索
java.searchBook(key: String, searchScope: String? = null)
```

- 添加书架

```js
java.addBook(bookUrl: String)
```

- 打开源界面

```js
* @param name 为"sort"打开订阅源分类界面、为"rss"打开订阅源正文界面、为"explore"打开书源发现界面、"search"打开书籍搜索界面、"login"打开源登录界面
* @param url 为传递到界面的链接，"sort"时为分类链接、"rss"时为正文链接、"explore"时为发现链接，"search"、"login"时该参数无意义
//特别说明，"sort"时url可以传序列化后的键值对用来打开多个分类界面
* @param title 为对应界面的标题，"search"时为搜索关键词，"login"时该参数无意义
* @param origin 打开指定源界面的源地址
java.open(name: String, url: String? = null, title: String? = null, origin: String? = null)
```

- 展示图片

```js
java.showPhoto(src: String)
```

### [SourceLoginJsExtensions](https://github.com/Luoyacheng/legado/blob/main/app/src/main/java/io/legado/app/ui/login/SourceLoginJsExtensions.kt)独有函数

> 只在`登录界面按钮`被触发、`界面按钮的回调`事件、`发现按钮`函数、`图片链接click键`、`购买规则`中有效

```js
//用内置浏览器打开本地html
* @param url 指定网页的基础URL，解决本地网页跨越问题
* @param html 加载的内容
* @param preloadJs 预注入js，用法同订阅源预注入js规则
* @param config 界面配置，json字符串，
java.showBrowser(url: String, html: String, preloadJs: String? = null, config: String? = null)
//复制文本到剪贴板
java.copyText(text: String)
//实时更新登录界面用户信息，upLoginData(null)会全部重置为默认值
java.upLoginData(data: Map<String, String?>?)
//刷新登录界面
java.reLoginView(deltaUp: Boolean = false)
//刷新书籍详情页
java.refreshBookInfo()
//刷新书籍目录页
java.refreshBookToc()
//刷新书籍正文内容
java.refreshContent()
//清除tts源的缓存，仅限tts源的登录界面
java.clearTtsCache()
//刷新发现，仅限发现按钮
java.refreshExplore()
```

[showBrowser](https://github.com/Luoyacheng/legado/wiki/java.showBrowser%E5%87%BD%E6%95%B0%E4%BB%8B%E7%BB%8D)函数介绍

[AnalyzeUrl](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeUrl.kt) 部分函数

> js中通过java.调用,只在`登录检查JS`规则中有效

```js
initUrl() //重新解析url,可以用于登录检测js登录后重新解析url重新访问
getHeaderMap().putAll(source.getHeaderMap(true)) //重新设置登录头
getStrResponse( jsStr: String? = null, sourceRegex: String? = null) //返回访问结果,文本类型,书源内部重新登录后可调用此方法重新返回结果
getResponse(): Response //返回访问结果,网络朗读引擎采用的是这个,调用登录后在调用这方法可以重新访问,参考阿里云登录检测
```

### [AnalyzeRule](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt) 部分函数

- 获取文本/文本列表

> `mContent` 待解析源代码，默认为当前页面\
> `isUrl` 链接标识，默认为`false`

```js
java.getString(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false)
java.getStringList(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false)
```

- 设置解析内容

```js
java.setContent(content: Any?, baseUrl: String? = null):
```

- 获取Element/Element列表

> 如果要改变解析源代码，请先使用`java.setContent`

```js
java.getElement(ruleStr: String)
java.getElements(ruleStr: String)
```

- 重新搜索书籍/重新获取目录url

> 只能在刷新目录之前使用,有些书源书籍地址和目录url会变

```js
java.reGetBook()
java.refreshTocUrl()
```

- 变量存取

```js
java.get(key)
java.put(key, value)
```

### [js扩展类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/JsExtensions.kt) 部分函数

- 链接解析[JsURL](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/utils/JsURL.kt)　

```js
java.toURL(url: String, baseUrl: String? = null): JsURL
```

- 获取SystemWebView User-Agent

```js
java.getWebViewUA(): String
```

- 网络请求

```js

java.ajax(urlStr, callTimeout: Int? = null): String

* 并发访问网络
* @param skipRateLimit 为true时不受源并发率限制
java.ajaxAll(urlList: Array<String>, skipRateLimit: Boolean = false): Array<StrResponse>

//ajaxTestAll会忽略网络访问错误，错误类型由callTime()获取，对应的错误码值（-1超过设定时间，-2超时，-3域名错误，-4连接被拒绝，-5连接被重置，-6SSL证书错误，-7其它错误），无错误时callTime()为响应时间
java.ajaxTestAll(urlList: Array<String>, timeout: Int, skipRateLimit: Boolean = false): Array<StrResponse>

java.connect(urlStr, header = null, callTimeout: Int? = null): StrResponse
//返回的StrResponse对象具有的方法 body() code() message() headers() raw() toString() callTime()

java.post(url: String, body: String, headerMap: Map<String, String>, timeout: Int? = null): Connection.Response
java.post(url: String, body: String, headerJson: String?): Connection.Response

java.get(url: String, headerMap: Map<String, String>, timeout: Int? = null): Connection.Response
java.get(url: String, headerJson: String?): Connection.Response

java.head(url: String, headerMap: Map<String, String>, timeout: Int? = null): Connection.Response
java.head(url: String, headerJson: String?): Connection.Response

* 使用webView访问网络
* @param html 直接用webView载入的html, 如果html为空直接访问url
* @param url html内如果有相对路径的资源不传入url访问不了
* @param js 用来取返回值的js语句, 没有就返回整个源代码
* @param cacheFirst 优先使用缓存,为true能提高访问速度
* @param delayTime 延迟执行js的时间，不填默认为0
* @return 返回js获取的内容
java.webView(html: String?, url: String?, js: String?, cacheFirst: Boolean = false, delayTime: Long = 0): String?

* 使用webView获取跳转url
java.webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String, cacheFirst: Boolean = false, delayTime: Long = 0): String?

* 使用webView获取资源url
java.webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String, cacheFirst: Boolean = false, delayTime: Long = 0): String?

* 使用内置浏览器打开链接，可用于获取验证码 手动验证网站防爬
* @param url 要打开的链接
* @param title 浏览器的标题
* @param html 本地html代码
java.startBrowser(url: String, title: String, html: String? = null)

* 使用内置浏览器打开链接，并等待网页结果 .body()获取网页内容
* @param refetchAfterSuccess 为false时获取最终展示界面的源码
java.startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean = false, html: String? = null): StrResponse
```

- 调试

```js
java.log(msg)
java.logType(var)
```

- 获取用户输入的验证码

```js
java.getVerificationCode(imageUrl)
```

- 弹窗提示

```js
java.longToast(msg: Any?)
java.toast(msg: Any?)
```

- 获取用户阅读配置

```js
java.getReadBookConfig(): String
java.getReadBookConfigMap(): Map<String, Any>
```

- 获取用户主题配置

```js
java.getThemeConfig(): String
java.getThemeConfigMap(): Map<String, Any?>
```

- 获取用户主题模式

```js
* @return 0 跟随系统，1 亮色主题，2 暗色主题，3 墨水屏
fun getThemeMode(): String
```

- 从网络(由java.cacheFile实现)、本地读取JavaScript文件，导入上下文请手动`eval(String(...))`

```js
java.importScript(url)
//相对路径支持android/data/{package}/cache
java.importScript(relativePath)
java.importScript(absolutePath)
```

- 缓存网络文件

```js
获取
java.cacheFile(url)
java.cacheFile(url,saveTime)
执行内容
eval(String(java.cacheFile(url)))
使缓存失效
cache.delete(java.md5Encode16(url))
```

- 获取网络压缩文件里面指定路径的数据 \*可替换Zip Rar 7Z

```js
java.get*StringContent(url: String, path: String): String

java.get*StringContent(url: String, path: String, charsetName: String): String

java.get*ByteArrayContent(url: String, path: String): ByteArray?

```

- URI编码

```js
java.encodeURI(str: String, enc: String = "UTF-8")
```

- base64

> flags参数可省略，默认Base64.NO\_WRAP，查看[flags参数说明](https://blog.csdn.net/zcmain/article/details/97051870)　

```js
java.base64Decode(str: String)
java.base64Decode(str: String, charset: String)
java.base64DecodeToByteArray(str: String, flags: Int)
java.base64Encode(str: String, flags: Int)
```

- ByteArray

```js
Str转Bytes
java.strToBytes(str: String)
java.strToBytes(str: String, charset: String)
Bytes转Str
java.bytesToStr(bytes: ByteArray)
java.bytesToStr(bytes: ByteArray, charset: String)
```

- Hex

```js
HexString 解码为字节数组
java.hexDecodeToByteArray(hex: String)
hexString 解码为utf8String
java.hexDecodeToString(hex: String)
utf8 编码为hexString
java.hexEncodeToString(utf8: String)
```

- 标识id

```js
java.randomUUID()
java.androidId()
```

- 繁简转换

```js
将文本转换为简体
java.t2s(text: String): String
将文本转换为繁体
java.s2t(text: String): String
```

- 时间格式化

```js
java.timeFormatUTC(time: Long, format: String, sh: Int): String?
java.timeFormat(time: Long): String
```

- html格式化

```js
java.htmlFormat(str: String): String
```

- 文件

> 所有对于文件的读写删操作都是相对路径,只能操作阅读缓存/android/data/{package}/cache/内的文件

```js
//文件下载 url用于生成文件名，返回文件路径
downloadFile(url: String): String
//文件解压,zipPath为压缩文件路径，返回解压路径
unArchiveFile(zipPath: String): String
unzipFile(zipPath: String): String
unrarFile(zipPath: String): String
un7zFile(zipPath: String): String
//文件夹内所有文件读取
getTxtInFolder(unzipPath: String): String
//读取文本文件
readTxtFile(path: String): String
//删除文件
deleteFile(path: String) 
```

### [js加解密类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/JsEncodeUtils.kt) 部分函数

> 提供在JavaScript环境中快捷调用crypto算法的函数，由[hutool-crypto](https://www.hutool.cn/docs/#/crypto/概述)实现\
> 由于兼容性问题，hutool-crypto当前版本为5.8.22

> 注意：如果输入的参数不是Utf8String 可先调用`java.hexDecodeToByteArray java.base64DecodeToByteArray`转成ByteArray

- 对称加密

> 输入参数key iv 支持ByteArray|**Utf8String**

```js
// 创建Cipher
java.createSymmetricCrypto(transformation, key, iv)
```

> 解密加密参数 data支持ByteArray|Base64String|HexString|InputStream

```js
//解密为ByteArray String
cipher.decrypt(data)
cipher.decryptStr(data)
//加密为ByteArray Base64字符 HEX字符
cipher.encrypt(data)
cipher.encryptBase64(data)
cipher.encryptHex(data)
```

- 非对称加密

> 输入参数 key支持ByteArray|**Utf8String**

```js
//创建cipher
java.createAsymmetricCrypto(transformation)
//设置密钥
.setPublicKey(key)
.setPrivateKey(key)

```

> 解密加密参数 data支持ByteArray|Base64String|HexString|InputStream

```js
//解密为ByteArray String
cipher.decrypt(data,  usePublicKey: Boolean? = true)
cipher.decryptStr(data, usePublicKey: Boolean? = true)
//加密为ByteArray Base64字符 HEX字符
cipher.encrypt(data,  usePublicKey: Boolean? = true)
cipher.encryptBase64(data,  usePublicKey: Boolean? = true)
cipher.encryptHex(data,  usePublicKey: Boolean? = true)
```

- 签名

> 输入参数 key 支持ByteArray|**Utf8String**

```js
//创建Sign
java.createSign(algorithm)
//设置密钥
.setPublicKey(key)
.setPrivateKey(key)
```

> 签名参数 data支持ByteArray|inputStream|String

```js
//签名输出 ByteArray HexString
sign.sign(data)
sign.signHex(data)
```

- 摘要

```js
java.digestHex(data: String, algorithm: String,): String?

java.digestBase64Str(data: String, algorithm: String,): String?
```

- md5

```js
java.md5Encode(str: String)
java.md5Encode16(str: String)
```

- HMac

```js
java.HMacHex(data: String, algorithm: String, key: String): String

java.HMacBase64(data: String, algorithm: String, key: String): String
```

## book对象的可用属性

### 属性

> 使用方法: 在js中或{{}}中使用book.属性的方式即可获取.如在正文内容后加上 ##{{book.name+"正文卷"+title}} 可以净化 书名+正文卷+章节名称（如 我是大明星正文卷第二章我爸是豪门总裁） 这一类的字符.

```js
bookUrl // 详情页Url(本地书源存储完整文件路径)
tocUrl // 目录页Url (toc=table of Contents)
origin // 书源URL(默认BookType.local)
originName //书源名称 or 本地书籍文件名
name // 书籍名称(书源获取)
author // 作者名称(书源获取)
kind // 分类信息(书源获取)
customTag // 分类信息(用户修改)
coverUrl // 封面Url(书源获取)
customCoverUrl // 封面Url(用户修改)
intro // 简介内容(书源获取)
customIntro // 简介内容(用户修改)
charset // 自定义字符集名称(仅适用于本地书籍)
type // 0:text 1:audio
group // 自定义分组索引号
latestChapterTitle // 最新章节标题
latestChapterTime // 最新章节标题更新时间
lastCheckTime // 最近一次更新书籍信息的时间
lastCheckCount // 最近一次发现新章节的数量
totalChapterNum // 书籍目录总数
durChapterTitle // 当前章节名称
durChapterIndex // 当前章节索引
durChapterPos // 当前阅读的进度(首行字符的索引位置)
durChapterTime // 最近一次阅读书籍的时间(打开正文的时间)
canUpdate // 刷新书架时更新书籍信息
order // 手动排序
originOrder //书源排序
variable // 自定义书籍变量信息(用于书源规则检索书籍信息)
```

## book对象的部分可用函数

- 自定义书籍变量存取

```js
book.putVariable(key: String, variable: String?)
book.getVariable(key: String): String?
```

## chapter对象的部分可用属性

> 使用方法: 在js中或{{}}中使用chapter.属性的方式即可获取.如在正文内容后加上 ##{{chapter.title+chapter.index}} 可以净化 章节标题+序号(如 第二章 天仙下凡2) 这一类的字符.

```js
url // 章节地址
title // 章节标题
baseUrl //用来拼接相对url
bookUrl // 书籍地址
index // 章节序号
resourceUrl // 音频真实URL
tag //
start // 章节起始位置
end // 章节终止位置
variable //变量
```

## chapter对象的部分可用函数

- 自定义章节变量存取

```js
chapter.putVariable(key: String, variable: String?)
chapter.getVariable(key: String): String?
//在函数回调或登录界面等地方调用，chapter自身不会进行保存，需要调用chapter.update()
```

- 章节信息存储

```js
 chapter.putLyric(value: String?) // 存储音频章节歌词
 chapter.putImgUrl(value: String?) // 存储章节图标链接，比如标题上的段评图标链接
```

## source对象的部分可用函数

- 获取书源url

```js
source.getKey()
```

- 书源变量存取

```js
source.putVariable(variable: String?)
source.getVariable()
```

- 自定义书源变量存取

```js
source.put(key: String, variable: String?)
source.get(key: String): String?
```

- 登录头操作

```js
获取登录头
source.getLoginHeader()
获取登录头某一键值
source.getLoginHeaderMap().get(key: String)
保存登录头
source.putLoginHeader(header: String)
清除登录头
source.removeLoginHeader()
```

- 用户登录信息操作

> 使用`登录UI`规则，并成功登录，阅读自动加密保存登录UI规则中除type为button的信息

```js
login函数获取登录信息
source.getLoginInfo()
login函数获取登录信息键值
source.getLoginInfoMap().get(key: String)
清除登录信息
source.removeLoginInfo()
login函数存放登录信息，  
在登录界面时请调用java.upLoginData
source.putLoginInfo()
```

- 书源缓存刷新

```js
刷新发现
source.refreshExplore()
刷新jslib
source.refreshJSLib()
```

## cookie对象的部分可用函数

```js
获取全部cookie
cookie.getCookie(url: String)
获取cookie某一键值
cookie.getKey(url: String, key: String)
设置cookie
cookie.setCookie(url: String, cookie: String)
替换cookie
cookie.replaceCookie(url: String, cookie: String)
删除cookie
cookie.removeCookie(url: String)
设置内置浏览器cookie
cookie.setWebCookie(url: String, cookie: String)
```

## cache对象的部分可用函数

> saveTime单位:秒，可省略\
> 保存至数据库和缓存文件(50M)，保存的内容较大时请使用`getFile putFile`

```js
保存,saveTime为0时无过期时间
cache.put(key: String, value: String, saveTime: Int = 0)
读取数据库,onlyDisk为true时只从磁盘读取
cache.get(key: String, onlyDisk: Boolean = false): String?
删除
cache.delete(key: String)
缓存文件内容
cache.putFile(key: String, value: String, saveTime: Int)
读取文件内容
cache.getFile(key: String): String?
保存到内存
cache.putMemory(key: String, value: Any)
读取内存
cache.getFromMemory(key: String): Any?
删除内存
cache.deleteMemory(key: String)
```

## 跳转外部链接/应用函数

```js
// 跳转外部链接，传入http链接或者scheme跳转到浏览器或其他应用
// 指定mimeType，可以跳转指定类型应用，例如（video/*）
java.openUrl(url: String, mimeType: String = null)
```

## 视频播放器函数

```js
* @param url 视频播放链接
* @param title 视频的标题
* @param isFloat 是否悬浮窗打开
java.openVideoPlayer(url: String, title: String, isFloat: Boolean = false)
```

## 单文件 JS 书源（mainJs）

书源可以不再写规则，而是用一份 JavaScript 脚本实现全部抓取流程：脚本保存在书源的 `mainJs` 字段，
该字段非空时优先走脚本抓取，不再解析规则字段。

导入方式：书源管理 → 右上角菜单 → 网络导入 / 本地导入 / 二维码导入，地址可以返回 JSON 合集，
也可以直接是 `.js` 脚本；也可以粘贴纯 JS 文本导入。

新建与编辑：书源管理 → 右上角菜单 → 「新建 JS 书源」打开带模板的代码编辑页；
列表里点击 JS 书源条目会**直接进入代码编辑页**（普通书源仍进规则编辑页），
保存时会重新执行脚本提取 `config`，提取失败会留在编辑页并提示原因。

脚本必须提供顶层 `config` 对象（兼容旧版 `source`），并按书源类型导出下列函数：

| 函数 | 必填 | 返回 |
| --- | --- | --- |
| `search(key, page)` | 文本源必填 | 书籍数组（`name`/`author`/`bookUrl`/`kind`/`intro`…） |
| `explore(url, page)` | 声明了 `exploreUrl` 时必填 | 同 `search` |
| `getBookInfo(book)` | 文件源必填（文本源可选） | 书籍字段对象，未定义时沿用搜索阶段字段 |
| `getChapters(book)` | 文本源必填 | 章节目录数组（`title`/`url`） |
| `getContent(chapter, book, nextChapterUrl)` | 文本源必填 | 正文字符串 |

```js
var config = {
    bookSourceUrl: "https://example.com/js",
    bookSourceName: "示例JS源",
    bookSourceGroup: "JS",
    bookSourceType: 0,
    enabled: true
};

function search(key, page = 1) {
    const body = java.ajax("https://example.com/search?q=" + encodeURIComponent(key));
    // 解析 body 后返回数组
    return [{ name: key, author: "作者", bookUrl: "https://example.com/book/1" }];
}

function getChapters(book) {
    return [{ title: "第一章", url: "https://example.com/c/1" }];
}

function getContent(chapter, book) {
    return java.ajax(chapter.url);
}
```

脚本作用域内可用：`java`（当前执行器）、`source`/`sourceApi`（书源对象）、`baseUrl`（书源 URL）、
`cookie`（CookieStore）、`cache`（CacheManager），以及**内置 CryptoJS**（无需自行引入）：

```js
CryptoJS.MD5("abc").toString();     // 900150983cd24fb0d6963f7d28e17f72
CryptoJS.SHA256("abc").toString();
CryptoJS.AES.encrypt("text", key, { mode: CryptoJS.mode.ECB }).toString();
```

`CryptoJS.lib.WordArray.random` 已接到宿主的 `SecureRandom`，可直接用于随机数。

> **CryptoJS 的可用范围**：单文件 JS 书源（本节）的脚本、书源/订阅源 `登录URL` 里的 JS **始终内置**，无需引入；
> 声明式书源/订阅源的规则 JS（`@js:`、`<js></js>`、URL/POST 里的 JS）只有在该源填写了 `jsLib`（内容非空即可）时才有内置 CryptoJS——`jsLib` 共享作用域构建时会自动装入，不填 `jsLib` 的源规则里没有；
> `<useweb>` 网页只注入 `java`/`source`/`cache` 和 `jsLib` 脚本本身，**不含 CryptoJS**，需要时请把 cryptojs 代码并入 `jsLib` 自行带上。

需要大量 64 位 / BigInt 运算（例如协议签名）时，可以把纯 JS 函数丢进沙箱单独执行：

```js
var out = java.getQuickJsSandbox().evalString("(function(){ return (BigInt(1) << BigInt(64)).toString(16); })()");
```

沙箱每次都是一个全新的空作用域：看不到 `java`/`source`/`cache`，也不会污染或读取书源主脚本的全局变量，
只按字符串返回结果（对象会转成 JSON），适合放签名、加密这类纯计算逻辑。

### 目录与详情字段

`getChapters` 返回目录后，引擎会自动回填这些 Book 字段（与声明式书源一致）：

* `totalChapterNum`：章节总数；
* `durChapterTitle`：当前阅读进度对应章节标题，详情页「目录」一行显示的就是它；
* `latestChapterTitle`：最后一章标题。

标题会按书源的替换规则/简繁设置处理。`getBookInfo` 也可以直接给出
`latestChapterTitle`、`durChapterTitle`、`totalChapterNum`，脚本给了就优先用脚本的值。

### 登录界面（loginUi v2）

单文件 JS 书源可以不给 `loginUrl`/`loginUi` 数据，改为在脚本里声明两个函数，由阅读负责渲染登录对话框：

```js
function loginUi(state) {
  // state 是上一次 loginAction 返回的 state（首次为 {}）
  return { rows: [
    { name: "刷新设备", type: "button", action: "refreshDevice" },
    { name: (state.reviewEnabled ? "✓ " : "") + "开启段评", type: "button", action: "enableReview" },
    { name: (!state.reviewEnabled ? "✓ " : "") + "关闭段评", type: "button", action: "disableReview" }
  ]}
}
function loginAction(action, state, form) {
  if (action === "disableReview") {
    source.put("fq_paracomment", "off")
    return { state: { reviewEnabled: false } }
  }
  return { state: { reviewEnabled: true } }
}
```

* `rows` 元素沿用登录界面行结构：`name` 显示名、`type` 取 `text`/`password`/`select`/`toggle`/`button`/`label`；
  输入行用 `key` 做表单键（v2 必需），候选项用 `options`（或 `chars`），`countdown` 给按钮冷却秒数。
* `loginAction` 返回值可选字段：`state`（回传后重新渲染）、`error`（`{字段: 提示}`）、`login`（保存为登录信息）、
  `close`（关闭对话框）。
* 脚本里同时声明 `loginUi` 函数和 `config.loginUi` 数据时导入会失败（只能二选一），且必须配对声明 `loginAction`。
* 无 `loginUrl` 的 v2 源也会显示登录入口（详情页/阅读页/听书页/书源列表）。

### 调试与限制

* 书源调试页可以对 JS 源跑完整链路（搜索 → 详情 → 目录 → 正文），日志里能看到每个函数 return 的 JSON。
* JS 源运行在按书源隔离的 Rhino 作用域中，未声明 `var/let/const` 的隐式全局变量会被拒绝。
* 沙箱是同进程隔离：没有独立进程与硬超时，脚本体积/返回值都有上限。
* 段评（`java.showBrowser` + WebView 回调）尚未支持 JS 源，其它宿主能力以本文档列出的为准。

