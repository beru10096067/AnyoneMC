package dev.tinymcserver.app

import android.app.Application
import dev.tinymcserver.app.core.i18n.I18n
import dev.tinymcserver.app.core.storage.Settings
import dev.tinymcserver.app.core.tunnel.Friends
import java.io.File
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 尽早初始化语言：用户偏好优先，否则按系统语言自动选择，保证首帧即为目标语言
        I18n.init(this)
        Settings.attach(this)
        Friends.attach(this)
        // beta3 までの frp の設定と実行ファイル。設定にはトークンが入っているので残さない
        thread(name = "frp-cleanup") { File(filesDir, "frp").deleteRecursively() }
    }
}
