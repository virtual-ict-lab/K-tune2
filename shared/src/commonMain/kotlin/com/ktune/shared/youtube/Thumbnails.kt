package com.ktune.shared.youtube

// 「=w120-h120-l90-rj」（ジャケット）や「=s108-c-k-c0x00ffffff-no-rj」（アカウント・アーティストの画像）、「=w544-c-h544-k-c0x00ffffff-no-l90-rj」（個人のチャンネルの画像）
private val googleSize = Regex("""=(w\d+|s\d+)[^/=]*$""")
private val ytimgQuality = Regex("""/(default|mqdefault|hqdefault|sddefault|maxresdefault|hq720)(\.jpg|\.webp)""")

/**
 * サムネイルURLを、表示サイズ（ピクセル）に合った画像のURLに書き換える。
 * 小さな一覧に大きな画像を読み込まないようにして、表示を速くする。
 */
fun thumbnailUrl(url: String?, sizePx: Int): String? {
    url ?: return null
    val px = sizePx.coerceIn(60, 1200)
    return when {
        // 例: https://lh3.googleusercontent.com/...=w120-h120-l90-rj
        "googleusercontent.com" in url || "ggpht.com" in url ->
            when (googleSize.find(url)?.groupValues?.get(1)?.first()) {
                's' -> url.replace(googleSize, "=s$px-c-k-c0x00ffffff-no-rj")
                'w' -> url.replace(googleSize, "=w$px-h$px-l90-rj")
                else -> "$url=w$px-h$px-l90-rj"
            }
        // 例: https://i.ytimg.com/vi/<id>/sddefault.jpg
        // それ以外（自分で設定したプレイリストの画像 /pl_c/... など）は、クエリの署名がないと
        // 読み込めないので、そのまま使う
        "ytimg.com" in url && ytimgQuality.containsMatchIn(url) -> {
            val quality = when {
                px <= 120 -> "default"
                px <= 320 -> "mqdefault"
                px <= 480 -> "hqdefault"
                else -> "sddefault"
            }
            url.replace(ytimgQuality, "/$quality.jpg").substringBefore("?")
        }
        else -> url
    }
}
