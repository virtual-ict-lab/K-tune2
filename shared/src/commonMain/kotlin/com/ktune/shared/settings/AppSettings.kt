package com.ktune.shared.settings

import com.ktune.shared.i18n.AppLanguage
import com.ktune.shared.i18n.I18n
import com.ktune.shared.i18n.Tr
import com.ktune.shared.i18n.tr
import com.ktune.shared.model.SongSort
import com.ktune.shared.player.EndAction
import com.ktune.shared.player.VolumeLeveler
import com.ktune.shared.storage.KeyValueStore
import com.ktune.shared.util.decodeOrNull
import com.ktune.shared.youtube.systemLocaleParts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 音源の音質。 */
@Serializable
enum class StreamQuality(private val labelTr: Tr, private val descriptionTr: Tr) {
    High(Tr("高音質", "High", "عالية", "Alta"), Tr("いちばん音質の良い音源", "Best available audio", "أفضل صوت متاح", "Plej bona disponebla sono")),
    Auto(Tr("自動", "Auto", "تلقائي", "Aŭtomata"), Tr("YouTube に任せる", "Let YouTube decide", "يقرّر YouTube", "YouTube decidu")),
    Low(Tr("低音質", "Low", "منخفضة", "Malalta"), Tr("通信量を節約", "Save data", "توفير البيانات", "Ŝpari datumojn")),
    ;

    val label: String get() = labelTr.text
    val description: String get() = descriptionTr.text
}

/** 画面の明るさ。 */
@Serializable
enum class ThemeMode(private val labelTr: Tr) {
    System(Tr("システムの設定に従う", "Follow system", "حسب إعدادات النظام", "Laŭ la sistemo")),
    Dark(Tr("ダーク", "Dark", "داكن", "Malhela")),
    Light(Tr("ライト", "Light", "فاتح", "Hela")),
    ;

    val label: String get() = labelTr.text
}

/**
 * ハイライトやシークバーに使える色。暗い背景用と明るい背景用で少し濃さを変える。
 * 設定には名前で保存するので、並び（色相の順）は入れ替えてもよいが、名前は変えない。
 */
@Serializable
enum class AccentColor(private val labelTr: Tr, val onDark: Long, val onLight: Long) {
    Pink(Tr("ピンク", "Pink", "وردي", "Rozkolora"), 0xFFFF5C7A, 0xFFD81B4A),
    Sakura(Tr("サクラ", "Sakura", "ساكورا", "Sakura"), 0xFFFFA4C0, 0xFFC2477A),
    Magenta(Tr("マゼンタ", "Magenta", "أرجواني", "Magenta"), 0xFFF06AF0, 0xFFAD1AAD),
    Red(Tr("レッド", "Red", "أحمر", "Ruĝa"), 0xFFFF5252, 0xFFD32F2F),
    Coral(Tr("コーラル", "Coral", "مرجاني", "Korala"), 0xFFFF8A70, 0xFFD84315),
    Orange(Tr("オレンジ", "Orange", "برتقالي", "Oranĝa"), 0xFFFF9E40, 0xFFE65100),
    Amber(Tr("アンバー", "Amber", "كهرماني", "Sukcena"), 0xFFFFC046, 0xFFC77800),
    Yellow(Tr("イエロー", "Yellow", "أصفر", "Flava"), 0xFFFFE66D, 0xFF9E7C00),
    // ロゴの円の色
    Lime(Tr("ライム", "Lime", "ليموني", "Flavverda"), 0xFFC6F432, 0xFF6B8E00),
    Green(Tr("グリーン", "Green", "أخضر", "Verda"), 0xFF66D17A, 0xFF2E7D32),
    Mint(Tr("ミント", "Mint", "نعناعي", "Mentverda"), 0xFF7EF0C0, 0xFF00875A),
    Teal(Tr("ティール", "Teal", "أزرق مخضر", "Bluverda"), 0xFF4DD0C4, 0xFF00796B),
    Cyan(Tr("シアン", "Cyan", "سيان", "Cejana"), 0xFF4DD8F0, 0xFF00838F),
    Sky(Tr("スカイ", "Sky blue", "سماوي", "Ĉielblua"), 0xFF8AD4FF, 0xFF0277BD),
    Blue(Tr("ブルー", "Blue", "أزرق", "Blua"), 0xFF64B5F6, 0xFF1565C0),
    Indigo(Tr("インディゴ", "Indigo", "نيلي", "Indigo"), 0xFF8C9EFF, 0xFF3949AB),
    Violet(Tr("バイオレット", "Violet", "بنفسجي مزرق", "Viola"), 0xFFA78BFA, 0xFF5E35B1),
    Purple(Tr("パープル", "Purple", "بنفسجي", "Purpura"), 0xFFC792EA, 0xFF7B1FA2),
    Lavender(Tr("ラベンダー", "Lavender", "خزامي", "Lavenda"), 0xFFD4B8FF, 0xFF8E6CC4),
    Brown(Tr("ブラウン", "Brown", "بني", "Bruna"), 0xFFD7A77F, 0xFF795548),
    Sand(Tr("サンド", "Sand", "رملي", "Sabla"), 0xFFE6CFA0, 0xFF8D6E3F),
    Gray(Tr("グレー", "Gray", "رمادي", "Griza"), 0xFFBDBDBD, 0xFF616161),
    // ダークでは白、ライトでは黒
    Mono(Tr("モノクロ", "Mono", "أحادي اللون", "Unukolora"), 0xFFF2F2F2, 0xFF212121),
    ;

    val label: String get() = labelTr.text
}

/** アプリの設定。画面と再生サービスの両方から読む。 */
@Serializable
data class Settings(
    val endAction: EndAction = EndAction.Autoplay,
    val qualityWifi: StreamQuality = StreamQuality.High,
    val qualityMobile: StreamQuality = StreamQuality.Auto,
    val qualityDownload: StreamQuality = StreamQuality.High,
    /**
     * この端末では「高音質」の音源が再生できなかった（読み込み中のまま始まらないなど）。
     * true のあいだは、高音質の設定でも「自動」と同じ音源を使う。再生サービスが見つけたときに true にする。
     */
    val highQualityUnsupported: Boolean = false,
    /** ライブラリの「ダウンロード」の曲の並べ方。 */
    val downloadSort: SongSort = SongSort.AddedReverse,
    /** アプリ内のプレイリストの曲の並べ方。 */
    val localPlaylistSort: SongSort = SongSort.Default,
    /** YouTube Music のプレイリスト・アルバムの曲の並べ方（browseId ごと）。「デフォルト」のものは入れない。 */
    val collectionSorts: Map<String, SongSort> = emptyMap(),
    /** 曲ごとの音量の差をなくす（ラウドネスノーマライズ）。 */
    val normalizeVolume: Boolean = true,
    /** 1曲の中の音量の変化を小さくする（小さい所を持ち上げ、大きい所を抑える）。 */
    val stableVolume: Boolean = false,
    /** 「音量を一定にする」の強さ。1 が 100%（0.1〜1）。 */
    val stableVolumeStrength: Float = VolumeLeveler.DEFAULT_AMOUNT,
    /** 左右の音を混ぜて、両耳から同じ音を出す。 */
    val mono: Boolean = false,
    /** 左右のバランス。-1 で左だけ、0 で中央、1 で右だけ。 */
    val balance: Float = 0f,
    val equalizerEnabled: Boolean = false,
    /** 各バンドの強さ（ミリベル）。空ならフラット。 */
    val equalizerLevels: List<Int> = emptyList(),
    /** 選んだプリセットの番号。手で調整したら -1。 */
    val equalizerPreset: Int = -1,
    /** 再生画面に巻き戻し・早送りボタンを出す。 */
    val seekButtons: Boolean = true,
    val seekBackSeconds: Int = 10,
    val seekForwardSeconds: Int = 10,
    /** Wi-Fi など従量制でない回線のときだけダウンロードする。 */
    val downloadWifiOnly: Boolean = true,
    /** 画面の明るさ。これまでの見た目に合わせて、最初はダーク。 */
    val themeMode: ThemeMode = ThemeMode.Dark,
    /** ボタンや選択中の項目などに使う色。 */
    val accentColor: AccentColor = AccentColor.Pink,
    /** 再生位置のバーの色。null ならハイライトカラーと同じ。 */
    val seekBarColor: AccentColor? = null,
    /** 歌詞を探す順番。 */
    val lyricsSources: List<SourceEntry> = SourceIds.lyricsBuiltins.map { SourceEntry(it) },
    /** 順番に関係なく、同期歌詞が見つかればそれを使う。 */
    val preferSyncedLyrics: Boolean = true,
    /** 曲の音声を取る順番。 */
    val songSources: List<SourceEntry> = SourceIds.songBuiltins.map { SourceEntry(it) },
    val songAddons: List<SongAddon> = emptyList(),
    /** 登録されている動画の音声をそのまま流す（MV と音源版の差し替えや、同じ曲の別の動画を探すことをしない）。 */
    val keepOriginalAudio: Boolean = false,
    /** 起動したときに、新しいバージョンがあるか調べて知らせる。 */
    val checkUpdates: Boolean = true,
    /** 「この版は通知しない」を選んだバージョン（例：v0.10.2）。 */
    val skippedUpdate: String? = null,
    /** 表示言語。null なら端末の言語に合わせる（[appLanguage]）。 */
    val language: AppLanguage? = null,
)

/** 実際に使う表示言語。選んでいなければ、端末の言語が日本語なら日本語、それ以外は英語。 */
val Settings.appLanguage: AppLanguage
    get() = language ?: AppLanguage.fromSystem(systemLocaleParts().first)

/** 巻き戻し・早送りの秒数として選べる値。 */
val SeekSecondsChoices = listOf(5, 10, 15, 30)

class AppSettings(private val store: KeyValueStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state.asStateFlow()

    init {
        applyLanguage()
    }

    /** 設定を変えて保存する。 */
    fun update(transform: (Settings) -> Settings) {
        _state.update(transform)
        applyLanguage()
        store.putString(KEY, json.encodeToString(Settings.serializer(), _state.value))
    }

    /**
     * 設定を変えるが、まだ保存しない。スライダーを動かしているあいだ、音にはすぐ反映しつつ、
     * 毎回保存しないようにするために使う。指を離したら [update] で保存する。
     */
    fun preview(transform: (Settings) -> Settings) {
        _state.update(transform)
        applyLanguage()
    }

    /** 画面の文字の言語を、設定に合わせる。 */
    private fun applyLanguage() {
        I18n.language = _state.value.appLanguage
    }

    fun setEndAction(action: EndAction) = update { it.copy(endAction = action) }

    private fun load(): Settings {
        json.decodeOrNull(Settings.serializer(), store.getString(KEY))?.let { return it }
        // v0.3 までは「キューの最後まで再生したら」だけを別に保存していた
        val oldEndAction = store.getString(OLD_KEY_END_ACTION)?.let { name -> EndAction.entries.firstOrNull { it.name == name } }
        return Settings(endAction = oldEndAction ?: EndAction.Autoplay)
    }

    private companion object {
        const val KEY = "settings"
        const val OLD_KEY_END_ACTION = "end_action"
    }
}

/** 端末のイコライザーの情報。プラットフォームごとに実装する。 */
interface EqualizerInfo {
    /** 各バンドの中心周波数（Hz）。 */
    val bandFrequencies: List<Int>
    /** 調整できる範囲（ミリベル）。 */
    val levelRange: IntRange
    val presetNames: List<String>
    fun presetLevels(index: Int): List<Int>
}
