package io.legado.app.help.glide

import com.bumptech.glide.load.Option
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import java.io.InputStream

object OkHttpModelLoader : ModelLoader<GlideUrl?, InputStream?> {

    val loadOnlyWifiOption = Option.memory("loadOnlyWifi", false)
    val sourceOriginOption = Option.memory<String>("sourceOrigin")
    val mangaOption = Option.memory<Boolean>("manga", false)

    /**
     * 漫画图片在书籍缓存目录里的落盘路径。
     *
     * 有这个选项时，[OkHttpStreamFetcher] 命中文件直接读本地、未命中则下载后写入同一文件，
     * 让 Glide 预加载与「书籍图片缓存」共用同一份数据，同一张图不再下载两次。
     */
    internal val mangaImageCacheOption = Option.memory<String>("mangaImageCachePath")

    override fun buildLoadData(
        model: GlideUrl,
        width: Int,
        height: Int,
        options: Options,
    ): ModelLoader.LoadData<InputStream?> = ModelLoader.LoadData(model, OkHttpStreamFetcher(model, options))

    override fun handles(model: GlideUrl): Boolean = true
}
