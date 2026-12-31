package com.ktune.shared.youtube

import com.ktune.shared.i18n.tr
import com.metrolist.innertubex.extraction.StreamResolveException

/** YouTube が「ログインが必要」と答えて、曲を渡さなかった。[message] は、そのまま画面に出せる説明。 */
class StreamRefusedException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/**
 * YouTube に「ログインが必要」と断られたか。年齢制限の曲は理由がはっきりしているので含めない。
 * 回線が疑われたときのほか、非公開の動画などでも同じ答えになる。
 */
internal fun isLoginRefusal(e: StreamResolveException): Boolean =
    e.reason != StreamResolveException.Reason.AGE_RESTRICTED &&
        e.diagnostics?.attempts.orEmpty().any { it.outcome == "playability:LOGIN_REQUIRED" }

/** 断られたときの説明。原因は断定できないので、考えられることと試せることを書き、最後に [details] を添える。 */
internal fun loginRefusalMessage(details: String): String = tr(
    "YouTube がこの曲の取得を断りました。今の回線からのアクセスが、自動アクセスと疑われている可能性があります。VPN や広告ブロックを切る、Wi-Fi とモバイル通信を切り替える、時間をおく、のどれかを試してください。曲が非公開になっている場合もあります。\n\n詳細: $details",
    "YouTube refused to provide this song. It may suspect automated access from your current connection. Try turning off any VPN or ad blocker, switching between Wi-Fi and mobile data, or waiting a while. The song may also be private.\n\nDetails: $details",
    "رفض YouTube توفير هذه الأغنية. ربما يشتبه في وصول آلي من اتصالك الحالي. جرّب إيقاف VPN أو مانع الإعلانات، أو التبديل بين Wi-Fi وبيانات الهاتف، أو الانتظار قليلًا. وقد تكون الأغنية خاصة.\n\nالتفاصيل: $details",
    "YouTube rifuzis doni ĉi tiun kanton. Eble ĝi suspektas aŭtomatan aliron de via nuna konekto. Provu malŝalti VPN aŭ reklamblokilon, ŝanĝi inter Wi-Fi kaj poŝtelefona reto, aŭ atendi iom. La kanto eble ankaŭ estas privata.\n\nDetaloj: $details",
)
