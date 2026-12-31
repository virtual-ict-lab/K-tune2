package com.ktune.shared

import com.ktune.shared.i18n.AppLanguage
import com.ktune.shared.i18n.I18n
import com.ktune.shared.youtube.isLoginRefusal
import com.ktune.shared.youtube.loginRefusalMessage
import com.metrolist.innertubex.extraction.StreamAttemptDiagnostic
import com.metrolist.innertubex.extraction.StreamDiagnostics
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.StreamResolveException.Reason
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** YouTube に断られたときだけ、回線の説明を出すこと。 */
class StreamFailureTest {
    private fun failure(reason: Reason, vararg outcomes: String) = StreamResolveException(
        reason = reason,
        message = "This track is unavailable.",
        diagnostics = StreamDiagnostics(outcomes.map { StreamAttemptDiagnostic("VISIONOS", null, "", it) }, false),
    )

    @Test
    fun loginRequiredIsARefusal() {
        assertTrue(isLoginRefusal(failure(Reason.UNAVAILABLE, "playability:UNPLAYABLE", "playability:LOGIN_REQUIRED", "playability:OK")))
    }

    @Test
    fun otherFailuresKeepTheirOwnMessage() {
        // 本当に再生できない曲・年齢制限・通信の失敗では、回線のせいにしない
        assertFalse(isLoginRefusal(failure(Reason.UNAVAILABLE, "playability:UNPLAYABLE", "playability:ERROR")))
        assertFalse(isLoginRefusal(failure(Reason.AGE_RESTRICTED, "playability:LOGIN_REQUIRED")))
        assertFalse(isLoginRefusal(StreamResolveException(Reason.NETWORK, "offline")))
    }

    @Test
    fun messageKeepsTheDetails() {
        val before = I18n.language
        try {
            I18n.language = AppLanguage.English
            val text = loginRefusalMessage("VISIONOS=playability:LOGIN_REQUIRED")
            assertTrue(text.startsWith("YouTube refused"))
            assertTrue(text.endsWith("VISIONOS=playability:LOGIN_REQUIRED"))
        } finally {
            I18n.language = before
        }
    }
}
