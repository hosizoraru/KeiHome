package os.kei.hyper.home.iconpack.apple

/** Exact products are confirmed separately from the deliberately system-only role fallback. */
internal object AppleSystemMappings {
  private fun app(id: String, name: String, bundle: String) = AppleAppMatch(id, name, "Apple", bundle)
  private val music = app("1108187390", "Apple Music", "com.apple.Music")
  private val store = app("system_appstore", "App Store", "com.apple.AppStore")
  private val settings = app("system_settings", "Settings", "com.apple.Preferences")
  private val macMusic = app("system_music", "Apple Music", "com.apple.Music")
  private val macSafari = app("system_safari", "Safari", "com.apple.Safari")
  private val finder = app("system_finder", "Finder", "com.apple.finder")
  private val siri = app("6758482875", "Siri", "com.apple.SiriApp")
  private val macSiri by lazy { app("system_siri", "Siri", "com.apple.siri") }
  private val feedback by lazy { app("system_feedback", "Feedback Assistant", "com.apple.appleseed.FeedbackAssistant") }
  private val roles = mapOf(
    "store" to store,
    "settings" to settings,
    "browser" to app("1146562112", "Safari", "com.apple.mobilesafari"),
    "mail" to app("1108187098", "Mail", "com.apple.mobilemail"),
    "calendar" to app("1108185179", "Calendar", "com.apple.mobilecal"),
    "gallery" to app("1584215428", "Photos", "com.apple.mobileslideshow"),
    "camera" to app("1584216193", "Camera", "com.apple.camera"),
    "clock" to app("1584215688", "Clock", "com.apple.mobiletimer"),
    "calculator" to app("1069511488", "Calculator", "com.apple.calculator"),
    "files" to app("1232058109", "Files", "com.apple.DocumentsApp"),
    "weather" to app("1069513131", "Weather", "com.apple.weather"),
    "notes" to app("1110145109", "Notes", "com.apple.mobilenotes"),
    "recorder" to app("1069512134", "Voice Memos", "com.apple.VoiceMemos"),
    "contacts" to app("1069512615", "Contacts", "com.apple.MobileAddressBook"),
    "wallet" to app("1160481993", "Apple Wallet", "com.apple.Passbook"),
    "messages" to app("1146560473", "Messages", "com.apple.MobileSMS"),
    "passwords" to app("6473799789", "Passwords", "com.apple.Passwords"),
    "findmy" to app("1514844621", "Find My", "com.apple.findmy"),
    "translate" to app("1514844618", "Translate", "com.apple.Translate"),
    "phone" to app("1146562108", "Phone", "com.apple.mobilephone"),
    "health" to app("1242545199", "Apple Health", "com.apple.Health"),
    "compass" to app("1067456176", "Compass", "com.apple.compass"),
    "tv" to app("1174078549", "Apple TV", "com.apple.tv"),
    "games" to app("6744464675", "Apple Games", "com.apple.games"),
    "music" to music,
    "books" to app("364709193", "Apple Books", "com.apple.iBooks"),
    "home" to app("1110145103", "Home", "com.apple.Home"),
    "retail" to app("375380948", "Apple Store", "com.apple.store.Jolly"),
    "research" to app("1463884356", "Apple Research", "com.apple.Research"),
    "podcasts" to app("525463029", "Apple Podcasts", "com.apple.podcasts"),
    "reminders" to app("1108187841", "Reminders", "com.apple.reminders"),
    "stocks" to app("1069512882", "Stocks", "com.apple.stocks"),
    "shortcuts" to app("915249334", "Shortcuts", "is.workflow.my.app"),
    "measure" to app("1383426740", "Measure", "com.apple.measure"),
    "magnifier" to app("1563316278", "Magnifier", "com.apple.Magnifier"),
    "tips" to app("1069509450", "Tips", "com.apple.tips"),
    "support" to app("1130498044", "Apple Support", "com.apple.supportapp"),
    "preview" to app("536344167", "Preview", "com.apple.Preview"),
    "freeform" to app("6443742539", "Freeform", "com.apple.freeform"),
    "maps" to app("915056765", "Apple Maps", "com.apple.Maps"),
  )
  private val roleAliases = mapOf(
    "browser" to listOf("浏览器", "browser", "網頁瀏覽器", "ブラウザ", "Safari"),
    "mail" to listOf("邮件", "電子郵件", "电子邮件", "郵件", "email", "mail", "メール", "Apple Mail"),
    "calendar" to listOf("日历", "日曆", "calendar", "カレンダー"),
    "gallery" to listOf("图库", "相册", "相簿", "gallery", "photos", "ギャラリー"),
    "camera" to listOf("相机", "相機", "camera", "カメラ"),
    "clock" to listOf("时钟", "時鐘", "clock", "時計"),
    "calculator" to listOf("计算器", "計算器", "計算機", "calculator", "電卓", "Apple Calculator"),
    "files" to listOf("文件管理", "文件管理器", "文件", "files", "file manager", "ファイル"),
    "weather" to listOf("天气", "天氣", "weather", "天気"),
    "notes" to listOf("笔记", "筆記", "便签", "便箋", "备忘录", "備忘錄", "記事", "notes", "メモ", "Apple Notes"),
    "recorder" to listOf("录音机", "錄音機", "recorder", "voice recorder", "Voice Memos", "ボイスレコーダー", "ボイスメモ"),
    "contacts" to listOf("联系人", "聯絡人", "通讯录", "通訊錄", "contacts", "連絡先", "Apple Contacts"),
    "wallet" to listOf("钱包", "錢包", "wallet", "Apple Wallet", "ウォレット"),
    "messages" to listOf("短信", "简讯", "簡訊", "信息", "訊息", "messages", "messaging", "メッセージ", "Apple Messages"),
    "passwords" to listOf("密码", "密碼", "密码管理", "密碼管理", "passwords", "password manager", "パスワード", "Apple Passwords"),
    "findmy" to listOf("查找", "查找设备", "查找設備", "尋找", "尋找裝置", "Find My", "Find Device", "Find My Device", "探す", "デバイスを探す"),
    "translate" to listOf("翻译", "翻譯", "translate", "translation", "翻訳", "Apple Translate"),
    "phone" to listOf("电话", "電話", "phone", "dialer", "ダイヤラー", "Apple Phone"),
    "feedback" to listOf("用户反馈", "用戶反饋", "使用者回饋", "服务与反馈", "服務與反饋", "服務與回饋",
      "feedback", "Feedback Assistant", "Services & feedback", "フィードバック", "フィードバックアシスタント"),
    "health" to listOf("小米运动健康", "小米運動健康", "Mi Fitness", "Xiaomi Health", "health", "Apple Health", "ヘルスケア"),
    "compass" to listOf("指南针", "指南針", "compass", "コンパス", "Apple Compass"),
    "tv" to listOf("小米视频", "小米視頻", "小米影片", "Mi Video", "tv", "Apple TV"),
    "siri" to listOf("超级小爱", "超級小愛", "小爱同学", "小愛同學", "XiaoAI", "Xiao AI", "Siri"),
    "games" to listOf("游戏中心", "遊戲中心", "games", "game center", "Apple Games", "ゲーム", "ゲームセンター"),
    "music" to listOf("音乐", "音樂", "music", "ミュージック", "Apple Music"),
    "settings" to listOf("设置", "設定", "settings", "システム設定", "Apple Settings"),
    "books" to listOf("图书", "圖書", "阅读", "閱讀", "多看阅读", "Books", "Apple Books", "ブック"),
    "home" to listOf("家庭", "智能家居", "Home", "Apple Home", "ホーム"),
    "retail" to listOf("小米商城", "Apple Store", "苹果零售店", "蘋果零售店"),
    "research" to listOf("小米健康研究", "健康研究", "Apple Research"),
    "podcasts" to listOf("播客", "Podcasts", "Apple Podcasts", "ポッドキャスト"),
    "reminders" to listOf("提醒事项", "提醒事項", "待办", "待辦", "待办事项", "Reminders", "リマインダー"),
    "stocks" to listOf("股票", "股市", "Stocks", "株価"),
    "shortcuts" to listOf("快捷指令", "自动化", "自動化", "Shortcuts", "ショートカット"),
    "measure" to listOf("测量", "測量", "测距仪", "測距儀", "Measure", "計測"),
    "magnifier" to listOf("放大器", "放大镜", "放大鏡", "Magnifier", "拡大鏡"),
    "tips" to listOf("玩机技巧", "使用技巧", "提示", "Tips", "ヒント"),
    "support" to listOf("客户支持", "客户服务", "售后服务", "Apple Support", "Support", "サポート"),
    "preview" to listOf("AI扫描", "文档扫描", "文件预览", "预览", "預覽", "Preview", "プレビュー"),
    "freeform" to listOf("无边记", "無邊記", "白板", "自由画布", "Freeform", "フリーボード"),
    "maps" to listOf("地图", "地圖", "Maps", "Apple Maps", "地図"),
  ).flatMap { (role, aliases) -> aliases.map { AppleIconPolicy.normalize(it) to role } }.toMap()
  // These exact products may be user-installed; generic labels still require a system app.
  private val exactRoles = mapOf(
    "com.mi.health" to "health",
    "com.xiaomi.wearable" to "health",
    "com.miui.voiceassist" to "siri",
    "com.miui.voiceassistProxy" to "siri",
    "com.android.vending" to "store",
    "com.xiaomi.market" to "store",
    "com.xiaomi.mipicks" to "store",
    "com.oppo.market" to "store",
    "com.heytap.market" to "store",
    "com.bbk.appstore" to "store",
    "com.huawei.appmarket" to "store",
    "com.sec.android.app.samsungapps" to "store",
    "com.android.browser" to "browser",
    "com.miui.gallery" to "gallery",
    "com.android.gallery3d" to "gallery",
    "com.android.calendar" to "calendar",
    "com.android.deskclock" to "clock",
    "com.android.camera" to "camera",
    "com.android.settings" to "settings",
    "com.android.providers.downloads.ui" to "files",
    "com.android.fileexplorer" to "files",
    "com.mi.android.globalFileexplorer" to "files",
    "com.miui.weather2" to "weather",
    "com.miui.player" to "music",
    "com.miui.notes" to "notes",
    "com.mipay.wallet" to "wallet",
    "com.android.mms" to "messages",
    "com.xiaomi.finddevice" to "findmy",
    "com.miui.translation" to "translate",
    "com.xiaomi.aiasst.vision" to "translate",
    "com.android.dialer" to "phone",
    "com.miui.calculator" to "calculator",
    "com.android.calculator2" to "calculator",
    "com.android.soundrecorder" to "recorder",
    "com.miui.bugreport" to "feedback",
    "com.miui.miservice" to "feedback",
    "com.android.email" to "mail",
    "com.miui.compass" to "compass",
    "com.miui.videoplayer" to "tv",
    "com.miui.video" to "tv",
    "com.xiaomi.gamecenter" to "games",
    "com.xiaomi.mico" to "home",
    "com.duokan.reader" to "books",
    "com.xiaomi.shop" to "retail",
    "com.mi.healthresearch" to "research",
    "com.xiaomi.scanner" to "preview",
    "com.google.android.apps.adm" to "findmy",
    "com.xiaomi.station" to "files",
    "com.xiaomi.tinygame" to "games",
  )
  private val products = mapOf(
    "com.apple.android.music" to music,
    "com.apple.android.music.classical" to AppleAppMatch("1598433714", "Apple Music Classical", "Apple", "com.apple.music.classical"),
    "com.openai.chatgpt" to AppleAppMatch("6448311069", "ChatGPT", "OpenAI", "com.openai.chat"),
    "com.tencent.qqmusic" to AppleAppMatch("414603431", "QQ Music", "Tencent", "com.tencent.QQMusic"),
    "com.google.android.youtube" to AppleAppMatch("544007664", "YouTube", "Google", "com.google.ios.youtube"),
    "com.google.android.apps.maps" to AppleAppMatch("585027354", "Google Maps", "Google", "com.google.Maps"),
    "com.google.android.gm" to AppleAppMatch("422689480", "Gmail", "Google", "com.google.Gmail"),
    "com.android.chrome" to AppleAppMatch("535886823", "Chrome", "Google", "com.google.chrome.ios"),
    "org.telegram.messenger" to AppleAppMatch("686449807", "Telegram Messenger", "Telegram", "ph.telegra.Telegraph"),
    "org.telegram.messenger.web" to AppleAppMatch("686449807", "Telegram Messenger", "Telegram", "ph.telegra.Telegraph"),
    "com.whatsapp" to AppleAppMatch("310633997", "WhatsApp Messenger", "WhatsApp", "net.whatsapp.WhatsApp"),
    "com.spotify.music" to AppleAppMatch("324684580", "Spotify", "Spotify", "com.spotify.client"),
    "com.tencent.mm" to AppleAppMatch("414478124", "WeChat", "Tencent", "com.tencent.xin"),
    "com.google.android.googlequicksearchbox" to AppleAppMatch("284815942", "Google", "Google", "com.google.GoogleMobile"),
    "com.google.android.apps.docs" to AppleAppMatch("507874739", "Google Drive", "Google", "com.google.Drive"),
    "com.google.android.apps.photos" to AppleAppMatch("962194608", "Google Photos", "Google", "com.google.photos"),
    "com.google.android.apps.docs.editors.docs" to AppleAppMatch("842842640", "Google Docs", "Google", "com.google.Docs"),
    "com.google.android.apps.docs.editors.sheets" to AppleAppMatch("842849113", "Google Sheets", "Google", "com.google.Sheets"),
    "com.google.android.apps.docs.editors.slides" to AppleAppMatch("879478102", "Google Slides", "Google", "com.google.Slides"),
    "com.google.android.apps.translate" to AppleAppMatch("414706506", "Google Translate", "Google", "com.google.Translate"),
    "com.microsoft.office.outlook" to AppleAppMatch("951937596", "Microsoft Outlook", "Microsoft", "com.microsoft.Office.Outlook"),
    "com.microsoft.skydrive" to AppleAppMatch("477537958", "Microsoft OneDrive", "Microsoft", "com.microsoft.skydrive"),
    "com.microsoft.emmx" to AppleAppMatch("1288723196", "Microsoft Edge", "Microsoft", "com.microsoft.msedge"),
    // Verified CN & cross-platform presets (zero-network offline matching).
    "com.eg.android.AlipayGphone" to AppleAppMatch("333206289", "Alipay", "Alipay", "com.alipay.iphoneclient"),
    "com.taobao.taobao" to AppleAppMatch("387682726", "Taobao", "Taobao", "com.taobao.taobao4iphone"),
    "com.jingdong.app.mall" to AppleAppMatch("414245413", "JD", "JD.com", "com.360buy.jdmobile"),
    "com.sankuai.meituan" to AppleAppMatch("423084029", "Meituan", "Meituan", "com.meituan.imeituan"),
    "com.ss.android.ugc.aweme" to AppleAppMatch("1142110895", "Douyin", "Douyin", "com.ss.iphone.ugc.Aweme"),
    "tv.danmaku.bili" to AppleAppMatch("736536022", "bilibili", "bilibili", "tv.danmaku.bilianime"),
    "com.xingin.xhs" to AppleAppMatch("741292507", "Xiaohongshu", "Xingin", "com.xingin.discover"),
    "com.sina.weibo" to AppleAppMatch("350962117", "Weibo", "SINA", "com.sina.weibo"),
    "com.tencent.mobileqq" to AppleAppMatch("444934666", "QQ", "Tencent", "com.tencent.mqq"),
    "com.netease.cloudmusic" to AppleAppMatch("590338362", "NetEase Cloud Music", "NetEase", "com.netease.cloudmusic"),
    "com.autonavi.minimap" to AppleAppMatch("461703208", "Amap", "AutoNavi", "com.autonavi.amap"),
    "com.baidu.BaiduMap" to AppleAppMatch("452186370", "Baidu Maps", "Baidu", "com.baidu.map"),
    "com.alibaba.android.rimet" to AppleAppMatch("930368978", "DingTalk", "DingTalk", "com.laiwang.DingTalk"),
    "com.xunmeng.pinduoduo" to AppleAppMatch("1044283059", "Pinduoduo", "Pinduoduo", "com.xunmeng.pinduoduo"),
    "me.ele" to AppleAppMatch("507161324", "Ele.me", "Ele.me", "me.ele.ios.eleme"),
    "com.zhihu.android" to AppleAppMatch("432274380", "Zhihu", "Zhihu", "com.zhihu.ios"),
    "com.douban.frodo" to AppleAppMatch("907002334", "Douban", "Douban", "com.douban.frodo"),
    "cn.wps.moffice_eng" to AppleAppMatch("599852710", "WPS Office", "Kingsoft", "com.kingsoft.www.office.wpsoffice"),
    "ctrip.android.view" to AppleAppMatch("379395415", "Ctrip", "Ctrip", "ctrip.com"),
    "com.sdu.didi.psnger" to AppleAppMatch("554499054", "DiDi", "DiDi", "com.xiaojukeji.didi"),
    "com.baidu.searchbox" to AppleAppMatch("382201985", "Baidu", "Baidu", "com.baidu.BaiduMobile"),
    "com.smile.gifmaker" to AppleAppMatch("440948110", "Kuaishou", "Kuaishou", "com.jiangjia.gif"),
    "com.tencent.qqlive" to AppleAppMatch("458318329", "Tencent Video", "Tencent", "com.tencent.live4iphone"),
    "com.MobileTicket" to AppleAppMatch("564818797", "Railway 12306", "China Railway", "cn.12306.rails12306"),
    // Verified global presets.
    "com.discord" to AppleAppMatch("985746746", "Discord", "Discord", "com.hammerandchisel.discord"),
    "com.twitter.android" to AppleAppMatch("333903271", "X", "X Corp.", "com.atebits.Tweetie2"),
    "com.instagram.android" to AppleAppMatch("389801252", "Instagram", "Instagram", "com.burbn.instagram"),
    "com.facebook.katana" to AppleAppMatch("284882215", "Facebook", "Meta", "com.facebook.Facebook"),
    "com.facebook.orca" to AppleAppMatch("454638411", "Messenger", "Meta", "com.facebook.Messenger"),
    "com.zhiliaoapp.musically" to AppleAppMatch("835599320", "TikTok", "TikTok", "com.zhiliaoapp.musically"),
    "com.netflix.mediaclient" to AppleAppMatch("363590051", "Netflix", "Netflix", "com.netflix.Netflix"),
    "com.reddit.frontpage" to AppleAppMatch("1064216828", "Reddit", "Reddit", "com.reddit.Reddit"),
    "com.github.android" to AppleAppMatch("1477376905", "GitHub", "GitHub", "com.github.stormbreaker.prod"),
    "notion.id" to AppleAppMatch("1232780281", "Notion", "Notion", "notion.id"),
    "com.duolingo" to AppleAppMatch("570060128", "Duolingo", "Duolingo", "com.duolingo.DuolingoMobile"),
    "com.valvesoftware.android.steam.community" to AppleAppMatch("495369748", "Steam Mobile", "Valve", "com.valvesoftware.Steam"),
    "tv.twitch.android.app" to AppleAppMatch("460177396", "Twitch", "Twitch", "tv.twitch"),
    "com.Slack" to AppleAppMatch("618783545", "Slack", "Slack", "com.tinyspeck.chatlyio"),
    "us.zoom.videomeetings" to AppleAppMatch("546505307", "Zoom Workplace", "Zoom", "us.zoom.videomeetings"),
    "com.google.android.apps.tachyon" to AppleAppMatch("1096918571", "Google Meet", "Google", "com.google.Tachyon"),
    "com.google.android.calendar" to AppleAppMatch("909319292", "Google Calendar", "Google", "com.google.calendar"),
    "com.google.android.keep" to AppleAppMatch("1029207872", "Google Keep", "Google", "com.google.Keep"),
    "com.todoist" to AppleAppMatch("585829637", "Todoist", "Todoist", "com.todoist.mac.Todoist"),
    "com.x8bit.bitwarden" to AppleAppMatch("1137397744", "Bitwarden", "Bitwarden", "com.8bit.bitwarden"),
    "org.mozilla.firefox" to AppleAppMatch("989804926", "Firefox", "Mozilla", "org.mozilla.ios.Firefox"),
    "com.pinterest" to AppleAppMatch("429047995", "Pinterest", "Pinterest", "pinterest"),
    "com.linkedin.android" to AppleAppMatch("288429040", "LinkedIn", "LinkedIn", "com.linkedin.LinkedIn"),
    "com.airbnb.android" to AppleAppMatch("401626263", "Airbnb", "Airbnb", "com.airbnb.app"),
    "com.ubercab" to AppleAppMatch("368677368", "Uber", "Uber", "com.ubercab.UberClient"),
    "com.amazon.mShop.android.shopping" to AppleAppMatch("297606951", "Amazon Shopping", "Amazon", "com.amazon.Amazon"),
    "com.snapchat.android" to AppleAppMatch("447188370", "Snapchat", "Snap", "com.toyopagroup.picaboo"),
    "jp.naver.line.android" to AppleAppMatch("443904275", "LINE", "LINE", "jp.naver.line"),
    "com.kakao.talk" to AppleAppMatch("362057947", "KakaoTalk", "Kakao", "com.iwilab.KakaoTalk"),
    "jp.pxv.android" to AppleAppMatch("337248563", "pixiv", "pixiv", "net.pxv.iphone"),
  )

  // Verified CN responses omitted these products; automatic presets fall back to US storefront.
  private val cnSourceFallbacks = setOf(
    "284815942", "414706506", "1463884356", "324684580", "6448311069",
    "985746746", "835599320", "363590051", "1064216828", "1477376905",
    "460177396", "618783545", "1096918571", "1029207872", "429047995",
    "288429040", "297606951", "447188370", "443904275", "362057947", "337248563",
  )

  // Verified non-CN storefronts omitted these CN-exclusive products; fall back to CN storefront.
  private val nonCnSourceFallbacks = setOf(
    "387682726", "1142110895", "736536022", "590338362", "599852710",
  )

  fun defaultFor(target: AppleAppTarget, options: AppleIconOptions): AppleAppMatch? =
    defaultFor(target, options.platform)?.let {
      when {
        options.country == "cn" && it.id in cnSourceFallbacks -> it.copy(country = "us")
        options.country != "cn" && it.id in nonCnSourceFallbacks -> it.copy(country = "cn")
        else -> it
      }
    }

  fun defaultFor(target: AppleAppTarget, platform: ApplePlatform): AppleAppMatch? {
    if (platform == ApplePlatform.MACOS) {
      if (target.packageName == "com.apple.android.music") return macMusic
    } else {
      products[target.packageName]?.let { return it }
    }
    val role = exactRole(target) ?: if (target.system) role(target) else null
    if (role == "siri") return if (platform == ApplePlatform.MACOS) macSiri else siri
    if (role == "feedback") return feedback
    if (platform == ApplePlatform.MACOS) {
      return when (role) {
        "store" -> store
        "settings" -> settings
        "music" -> macMusic
        "browser" -> macSafari
        "files" -> finder
        else -> null
      }
    }
    return roles[role]
  }

  private fun exactRole(target: AppleAppTarget): String? {
    // HyperOS exposes either role from this APK, depending on the launcher label.
    if (target.packageName == "com.android.contacts") {
      return roleAliases[AppleIconPolicy.normalize(target.label)]
        ?.takeIf { it == "phone" || it == "contacts" } ?: "contacts"
    }
    return exactRoles[target.packageName]
  }

  private fun role(target: AppleAppTarget): String? {
    val name = AppleIconPolicy.normalize(target.label)
    if (("商店" in name && ("应用" in name || "软件" in name)) ||
      name in setOf("应用市场", "软件市场", "appstore", "playstore", "googleplaystore")) return "store"
    return roleAliases[name]
  }

  fun localSearch(term: String, platform: ApplePlatform): List<AppleAppMatch> {
    val name = AppleIconPolicy.normalize(term)
    return when {
      name in setOf("appstore", "苹果应用商店", "appleappstore", "应用商店", "软件商店", "苹果商店") -> listOf(store)
      name in setOf("settings", "设置", "設定", "applesettings", "システム設定") -> listOf(settings)
      platform == ApplePlatform.MACOS && name in setOf("applemusic", "音乐", "音樂", "ミュージック") -> listOf(macMusic)
      platform == ApplePlatform.MACOS && name == "safari" -> listOf(macSafari)
      platform == ApplePlatform.MACOS && name in setOf("finder", "访达", "訪達") -> listOf(finder)
      platform != ApplePlatform.MACOS && name == "applemusic" -> listOf(music)
      else -> when (val role = roleAliases[name]) {
        "siri" -> listOf(if (platform == ApplePlatform.MACOS) macSiri else siri)
        "feedback" -> listOf(feedback)
        "settings" -> listOf(settings)
        "music", "browser", "files" -> emptyList()
        else -> if (platform == ApplePlatform.MACOS) emptyList() else listOfNotNull(roles[role])
      }
    }
  }
}
