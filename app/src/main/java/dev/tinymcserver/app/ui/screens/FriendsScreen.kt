package dev.tinymcserver.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import dev.tinymcserver.app.core.i18n.ja
import dev.tinymcserver.app.core.model.InstanceConfig
import dev.tinymcserver.app.core.model.InstanceState
import dev.tinymcserver.app.core.server.ServerManager
import dev.tinymcserver.app.core.tunnel.Friends
import dev.tinymcserver.app.core.tunnel.Problem
import dev.tinymcserver.app.core.tunnel.TunnelState
import dev.tinymcserver.app.ui.AppViewModel

private const val ACCOUNT_PAGE = "https://playit.gg/account"

/** サーバー一覧の先頭に出す入口。いまの状態が一目で分かるようにする */
@Composable
fun FriendsCard(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val s by Friends.tunnel.state.collectAsState()
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().clickable { onOpen() },
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.Group, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(ja("友達を呼ぶ", "Invite friends", "邀请朋友"), style = MaterialTheme.typography.titleMedium)
                Text(
                    problemText(s) ?: when {
                        s.claimUrl != null -> ja("準備の途中です。押すと続きへ", "Setup in progress. Tap to continue", "准备尚未完成，点按继续")
                        !s.linked -> ja("離れた友達も入れるようにする（最初に1回だけ準備）", "Let friends join from anywhere (one-time setup)", "让远方的朋友也能加入（只需准备一次）")
                        !s.enabled -> ja("オフ", "Off", "已关闭")
                        s.address == null -> ja("アドレスを準備しています", "Getting your address", "正在准备地址")
                        s.online -> s.address.orEmpty()
                        else -> ja("サーバーを起動すると、友達が入れます", "Friends can join once a server is running", "启动服务器后，朋友即可加入")
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val address = s.address
            if (s.linked && address != null) {
                IconButton(onClick = { shareAddress(ctx, address, null) }) {
                    Icon(Icons.Filled.Share, contentDescription = ja("アドレスを送る", "Share address", "发送地址"))
                }
            } else {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
    }
}

/** サーバー画面の上に出す1行。このサーバーに友達が入れるかどうかと、次にすることを示す */
@Composable
fun FriendsBar(server: InstanceConfig, serverId: String, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val s by Friends.tunnel.state.collectAsState()
    val address = s.address.takeIf { s.linked && s.enabled }
    val here = s.online && s.serving == serverId
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    address == null -> ja("離れた友達も入れるようにできます", "Friends can join from anywhere", "可以让远方的朋友也加入")
                    s.problem != null -> ja("友達用アドレス：つながっていません", "Friend address: not connected", "朋友用地址：未连接")
                    here -> ja("友達用アドレス：", "Friend address:", "朋友用地址：")
                    s.online -> ja("友達用アドレスは、別のサーバーにつながっています", "The friend address points to another server", "朋友用地址当前连接到另一个服务器")
                    else -> ja("友達用アドレス（サーバーを起動するとつながります）", "Friend address (connects when the server starts)", "朋友用地址（启动服务器后连接）")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (address != null) {
                Text(address, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (address != null) {
            IconButton(onClick = { shareAddress(ctx, address, server.takeIf { here || !s.online }) }) {
                Icon(Icons.Filled.Share, contentDescription = ja("アドレスを送る", "Share address", "发送地址"))
            }
        }
        FilledTonalButton(onClick = onOpen) { Text(ja("友達を呼ぶ", "Invite friends", "邀请朋友")) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(vm: AppViewModel, nav: NavController) {
    val s by Friends.tunnel.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ja("友達を呼ぶ", "Invite friends", "邀请朋友")) },
                navigationIcon = {
                    IconButton(onClick = { if (nav.previousBackStackEntry != null) nav.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = ja("戻る", "Back", "返回"))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ProblemCard(s)
            val address = s.address
            if (s.linked && address != null) PlaySteps(vm, nav, s, address) else SetupSteps(s)
            if (s.linked) LinkSettings(s)
        }
    }
}

/** 最初の1回だけの準備。いまの番の手順にだけ、説明とボタンを出す */
@Composable
private fun SetupSteps(s: TunnelState) {
    val ctx = LocalContext.current
    val url = s.claimUrl
    val now = if (s.linked) 3 else if (url != null) 2 else 1

    Text(ja("最初の1回だけの準備", "One-time setup", "首次准备（只需一次）"), style = MaterialTheme.typography.titleLarge)
    Text(
        ja("離れた友達も、このスマホのサーバーに入れるようになります。無料で、ルーターの設定は要りません。",
            "Friends anywhere will be able to join the server on this phone. It's free and needs no router setup.",
            "远方的朋友也能加入这部手机上的服务器。免费，无需设置路由器。"),
    )
    Step(1, now, ja("playit.gg を開く", "Open playit.gg", "打开 playit.gg")) {
        Text(ja("スマホと友達をつなぐ、外部の無料サービスです。", "A free outside service that connects your phone and your friends.", "这是连接手机与朋友的外部免费服务。"))
        Button(onClick = { open(ctx, Friends.tunnel.link()) }, modifier = Modifier.fillMaxWidth()) {
            Text(ja("playit.gg を開く", "Open playit.gg", "打开 playit.gg"))
        }
    }
    Step(2, now, ja("ログインして、承認する", "Log in and approve", "登录并批准")) {
        Text(
            ja("開いたページは英語です。次の順に押します。\n・初めての人は「Create account」（メールアドレスとパスワードを決める）、2回目からは「Sign in」\n・「Continue」\n・「Add Agent」（名前はそのままで大丈夫）\n・ページを閉じて、このアプリに戻る",
                "On the page that opened:\n- Tap Create account (or Sign in if you have one)\n- Tap Continue\n- Tap Add Agent (you can keep the name as is)\n- Close the page and come back to this app",
                "打开的页面是英文，请按以下顺序点按：\n・首次使用点「Create account」（设置邮箱和密码），之后点「Sign in」\n・「Continue」\n・「Add Agent」（名称保持不变即可）\n・关闭页面，回到本应用"),
        )
        if (s.problem == null) {
            Busy(
                if (s.claimOpened) ja("「Add Agent」が押されるのを待っています", "Waiting for you to tap Add Agent", "正在等待点按「Add Agent」")
                else ja("ログインを待っています", "Waiting for you to log in", "正在等待登录"),
            )
        }
        OutlinedButton(onClick = { if (url != null) open(ctx, url) }, modifier = Modifier.fillMaxWidth()) {
            Text(ja("もう一度ページを開く", "Open the page again", "再次打开页面"))
        }
        TextButton(onClick = { Friends.tunnel.cancelLink() }) { Text(ja("やめる", "Cancel", "取消")) }
    }
    Step(3, now, ja("友達用のアドレスを受け取る（自動）", "Get your friend address (automatic)", "获取朋友用地址（自动）")) {
        if (!s.enabled) Text(ja("下のスイッチをオンにすると、受け取れます。", "Turn on the switch below to get it.", "打开下方开关即可获取。"))
        else if (s.problem == null) Busy(ja("アドレスを準備しています", "Getting your address", "正在准备地址"))
    }
    Note(
        ja("通信は playit.gg の中継サーバーを通ります。", "Traffic goes through playit.gg's relay servers.", "流量会经过 playit.gg 的中继服务器。"),
    )
}

/** 準備が済んだ後の、遊ぶたびの手順 */
@Composable
private fun PlaySteps(vm: AppViewModel, nav: NavController, s: TunnelState, address: String) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val instances by vm.instances.collectAsState()
    val states = instances.map { inst ->
        key(inst.id) { ServerManager.controller(ctx, inst).state.collectAsState().value.state }
    }
    val serving = instances.indexOfFirst { it.id == s.serving }
    val ready = s.online && states.getOrNull(serving) == InstanceState.RUNNING
    val starting = states.any { it == InstanceState.RUNNING || it == InstanceState.STARTING }
    // 友達に伝えるバージョンは、つながっているサーバーのもの。1つしかなければ、起動前でも分かる
    val server = (instances.getOrNull(serving) ?: instances.singleOrNull())?.config

    Text(ja("友達と遊ぶ手順", "Play with friends", "与朋友一起玩的步骤"), style = MaterialTheme.typography.titleLarge)
    Step(
        1,
        if (ready) 2 else 1,
        if (ready) ja("「${server?.name}」に友達が入れます", "Friends can join \"${server?.name}\"", "朋友可以加入「${server?.name}」了") else ja("サーバーを起動する", "Start your server", "启动服务器"),
    ) {
        when {
            !s.enabled -> Text(ja("友達用アドレスがオフです。下のスイッチをオンにしてください。", "The friend address is off. Turn on the switch below.", "朋友用地址已关闭，请打开下方开关。"))
            starting -> if (s.problem == null) Busy(ja("起動しています。終わると、友達が入れます", "Starting. Friends can join when it's done", "正在启动，完成后朋友即可加入"))
            instances.isEmpty() -> {
                Text(ja("まだサーバーがありません。", "You don't have a server yet.", "还没有服务器。"))
                Button(onClick = { nav.navigate("wizard") }, modifier = Modifier.fillMaxWidth()) {
                    Text(ja("サーバーを作る", "Create a server", "创建服务器"))
                }
            }
            else -> {
                val only = instances.singleOrNull()
                Text(
                    if (only != null) ja("開いた画面の右上にある「起動」を押します。", "Tap Start at the top right of the next screen.", "在打开的页面右上角点「启动」。")
                    else ja("遊ぶサーバーを開き、右上の「起動」を押します。", "Open the server you want and tap Start at the top right.", "打开要玩的服务器，点右上角的「启动」。"),
                )
                Button(
                    onClick = { if (only != null) nav.navigate("console/${only.id}") { popUpTo("list") } else nav.popBackStack("list", false) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (only != null) ja("「${only.config.name}」を開く", "Open \"${only.config.name}\"", "打开「${only.config.name}」") else ja("サーバーを選ぶ", "Choose a server", "选择服务器"))
                }
            }
        }
    }
    Step(2, 2, ja("友達にアドレスを送る", "Send the address to friends", "把地址发给朋友")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(address, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { clipboard.setText(AnnotatedString(address)) }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = ja("コピー", "Copy", "复制"))
            }
        }
        Button(onClick = { shareAddress(ctx, address, server) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Share, contentDescription = null)
            Text(ja("  友達に送る", "  Send to friends", "  发给朋友"))
        }
        Note(
            ja("アドレスは毎回同じなので、送るのは1回で大丈夫です。知っている人は誰でも入れるので、友達だけに送ってください。",
                "The address stays the same, so you only send it once. Anyone who knows it can join, so send it only to friends.",
                "地址每次都相同，只需发送一次。知道地址的人都能加入，请只发给朋友。"),
        )
    }
    Step(3, 3, ja("友達がマイクラで入る", "Friends join in Minecraft", "朋友在 Minecraft 中加入")) {
        val version = server?.let { " ${it.mcVersion}" }.orEmpty()
        Text(
            ja("・Java版$version を開く\n・「マルチプレイ」→「サーバーを追加」\n・「サーバーアドレス」に貼り付けて「完了」\n・一覧に出たサーバーを選んで入る",
                "- Open Java Edition$version\n- Multiplayer > Add Server\n- Paste it into Server Address, then Done\n- Pick the server from the list and join",
                "・打开 Java 版$version\n・「多人游戏」→「添加服务器」\n・粘贴到「服务器地址」，点「完成」\n・在列表中选择服务器并加入"),
        )
        if (server?.type?.isModLoader == true) {
            Text(ja("・${server.type.display} と、サーバーと同じModも必要（サーバー専用のModは不要）", "- They also need ${server.type.display} and the same mods (except server-only ones)", "・还需要 ${server.type.display} 以及与服务器相同的模组（仅服务端的模组除外）"))
        }
        if (server?.whitelist == true) {
            Text(ja("・ホワイトリストがオンです。先に、サーバー画面の「プレイヤー」で友達を追加してください", "- The whitelist is on. Add your friends under Players on the server screen first", "・白名单已开启。请先在服务器页面的「玩家」中添加朋友"))
        }
        Note(ja("統合版（スマホ、Switchなど）のマイクラからは、そのままでは入れません。", "Bedrock Edition (phones, Switch and so on) can't join as is.", "基岩版（手机、Switch 等）无法直接加入。"))
    }
}

@Composable
private fun LinkSettings(s: TunnelState) {
    var confirmUnlink by remember { mutableStateOf(false) }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(ja("サーバーの起動に合わせて自動でつなぐ", "Connect automatically when a server starts", "服务器启动时自动连接"), Modifier.weight(1f))
        Switch(checked = s.enabled, onCheckedChange = { Friends.tunnel.setEnabled(it) })
    }
    TextButton(onClick = { confirmUnlink = true }) { Text(ja("playit.gg との連携を解除", "Unlink playit.gg", "解除与 playit.gg 的关联")) }

    if (confirmUnlink) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text(ja("連携を解除しますか？", "Unlink?", "要解除关联吗？")) },
            text = {
                Text(
                    ja("友達は今のアドレスで入れなくなります。もう一度連携すると、アドレスが変わります。",
                        "Friends can no longer join with this address. Linking again gives you a new one.",
                        "朋友将无法再用当前地址加入。重新关联后地址会改变。"),
                )
            },
            confirmButton = {
                TextButton(onClick = { Friends.tunnel.unlink(); confirmUnlink = false }) { Text(ja("解除", "Unlink", "解除")) }
            },
            dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text(ja("やめる", "Cancel", "取消")) } },
        )
    }
}

/** 番号付きの手順1つ。[now] より前は済み、後はまだの見た目にし、中身は今の番だけ出す */
@Composable
private fun Step(number: Int, now: Int, title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val done = number < now
    val current = number == now
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (current) colors.surfaceVariant else colors.surface,
            contentColor = if (current || done) colors.onSurface else colors.onSurfaceVariant,
        ),
        border = if (current) BorderStroke(1.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(28.dp).background(if (done || current) colors.primary else colors.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (done) {
                    Icon(Icons.Filled.Check, contentDescription = ja("済み", "Done", "完成"), tint = colors.onPrimary, modifier = Modifier.size(18.dp))
                } else {
                    Text("$number", color = if (current) colors.onPrimary else colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                }
            }
            Column(Modifier.weight(1f).padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (current) content()
            }
        }
    }
}

@Composable
private fun ProblemCard(s: TunnelState) {
    val ctx = LocalContext.current
    val text = problemText(s) ?: return
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text)
            if (s.detail.isNotBlank()) Text(s.detail, style = MaterialTheme.typography.bodySmall)
            if (s.problem == Problem.VERIFY_EMAIL || s.problem == Problem.LIMIT || s.problem == Problem.DISABLED) {
                OutlinedButton(onClick = { open(ctx, ACCOUNT_PAGE) }) {
                    Text(ja("playit.gg を開く", "Open playit.gg", "打开 playit.gg"))
                }
            }
        }
    }
}

private fun problemText(s: TunnelState): String? = when (s.problem) {
    null -> null
    Problem.NETWORK -> ja("playit.gg につながりません。通信を確認してください。自動でやり直します。",
        "Can't reach playit.gg. Check your connection. Retrying automatically.",
        "无法连接 playit.gg，请检查网络。会自动重试。")
    Problem.REJECTED -> ja("承認されませんでした。もう一度お試しください。", "The request was declined. Please try again.", "未获批准，请重试。")
    Problem.EXPIRED -> ja("承認の期限が切れました。もう一度お試しください。", "The request expired. Please try again.", "批准已过期，请重试。")
    Problem.VERIFY_EMAIL -> ja("playit.gg でメールアドレスの確認が必要です。済むと、自動で続きが進みます。",
        "playit.gg needs you to verify your email. This continues by itself once you do.",
        "需要在 playit.gg 验证邮箱，完成后会自动继续。")
    Problem.LIMIT -> ja("playit.gg の無料枠の上限です。使っていないトンネルか端末を、playit.gg で消してください。",
        "You reached the playit.gg free limit. Remove an unused tunnel or agent on playit.gg.",
        "已达到 playit.gg 免费额度上限。请在 playit.gg 删除不用的隧道或设备。")
    Problem.DISABLED -> ja("このアドレスは playit.gg で止められています。", "playit.gg has disabled this address.", "此地址已被 playit.gg 停用。")
    Problem.KEY_REVOKED -> ja("playit.gg との連携が切れました。もう一度連携してください。",
        "The link to playit.gg was removed. Please link again.",
        "与 playit.gg 的关联已断开，请重新关联。")
    Problem.AGENT_FAILED -> ja("接続ソフトが止まりました。自動でやり直します。", "The connector stopped. Retrying automatically.", "连接程序已停止，会自动重试。")
    Problem.OTHER -> ja("playit.gg でエラーが起きました。", "playit.gg returned an error.", "playit.gg 发生错误。")
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        Text(text)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun open(ctx: Context, url: String) {
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** 受け取った友達が、そのまま入れるだけの情報を付ける */
private fun shareAddress(ctx: Context, address: String, server: InstanceConfig?) {
    val version = server?.let { "\n" + ja("バージョン: ", "Version: ", "版本：") + "Java ${it.mcVersion} (${it.type.display})" }.orEmpty()
    val text = ja("マイクラで一緒に遊ぼう！\n「マルチプレイ」→「サーバーを追加」に、このアドレスを入れてね。\n\n",
        "Join my Minecraft server!\nMultiplayer > Add Server, then enter this address:\n\n",
        "一起来玩 Minecraft 吧！\n在「多人游戏」→「添加服务器」中输入这个地址：\n\n") + address + version
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
