package dev.lovkvist.listening.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.lovkvist.listening.data.PracticeSource
import dev.lovkvist.listening.data.anki.FieldMapping
import dev.lovkvist.listening.data.anki.Preset
import dev.lovkvist.listening.text.Language
import dev.lovkvist.listening.ui.theme.DarkMode
import dev.lovkvist.listening.ui.theme.Palette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class Settings(
    val language: Language,
    val preset: Preset,
    val mapping: FieldMapping,
    val speed: Float,
    val delayMs: Long,
    /** After this many plays a sentence is marked Crystal Clear and the next one starts; 0 = off. */
    val autoClearAfter: Int,
    val source: PracticeSource,
    /** Look for a new release on GitHub when the app starts. */
    val checkUpdates: Boolean,
    /** Subtitles downloaded with YouTube videos as the translation (English if missing); null = none. */
    val translation: Language?,
    /** A palette id from [Palette.all], or [Palette.MATERIAL_YOU]. */
    val theme: String,
    /** Light or dark for Material You. */
    val darkMode: DarkMode,
    /** Unknown words a sentence may have and still be practiced: 0 (n+0) to [MAX_UNKNOWN_WORDS], or [ALL_WORDS] (n+∞: every sentence). */
    val maxUnknownWords: Int,
    /** After the plays set by [autoClearAfter]: skip the sentence instead of marking it Crystal Clear. */
    val autoAdvanceSkip: Boolean,
    /** The first-run setup was finished or skipped. */
    val onboardingDone: Boolean,
    /** A double tap on the headset button marks Crystal Clear instead of skipping. */
    val headsetDoubleTapClear: Boolean = false,
    /** Songs: after each play, a silence as long as the line, to sing it back. */
    val singBack: Boolean = true,
    /** The pattern of plays and speeds ([dev.lovkvist.listening.playback.PlayPattern.format]); empty = the default one. */
    val playPattern: String = "",
    /** Auto-advance follows [playPattern] instead of [autoClearAfter] plays at one speed. */
    val patternOn: Boolean = false,
    /** Address of the voice server on the user's computer for sound training; empty when none is set. */
    val soundServerUrl: String = "",
    /** The secret the sound training service asks for. */
    val soundToken: String = "",
    /** Japanese: practice only sentences where this sound phenomenon can be heard (a [dev.lovkvist.listening.text.Phenomenon] id); empty = all. */
    val soundFilter: String = "",
    /** Languages starred in the language menus; they're listed first. */
    val favoriteLanguages: Set<Language> = emptySet(),
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val language = stringPreferencesKey("language")
        val speed = floatPreferencesKey("speed")
        val delayMs = longPreferencesKey("delay_ms")
        val autoClearAfter = intPreferencesKey("auto_clear_after")
        val checkUpdates = booleanPreferencesKey("check_updates")
        val translationLanguage = stringPreferencesKey("translation_language")
        val theme = stringPreferencesKey("theme")
        val darkMode = stringPreferencesKey("dark_mode")
        val maxUnknownWords = intPreferencesKey("max_unknown_words")
        val autoAdvanceSkip = booleanPreferencesKey("auto_advance_skip")
        val playPattern = stringPreferencesKey("play_pattern")
        val patternOn = booleanPreferencesKey("pattern_on")
        val onboardingDone = booleanPreferencesKey("setup_guide_seen")
        val favoriteLanguages = stringSetPreferencesKey("favorite_languages")
        val headsetDoubleTapClear = booleanPreferencesKey("headset_double_tap_clear")
        val singBack = booleanPreferencesKey("sing_back")
        val soundServerUrl = stringPreferencesKey("sound_server_url")
        val soundToken = stringPreferencesKey("sound_token")
        val soundFilter = stringPreferencesKey("sound_filter")

        // Japanese keeps the key from before other languages existed.
        fun preset(l: Language) = stringPreferencesKey(if (l == Language.JAPANESE) "preset" else "preset_${l.code}")

        // Per-preset overrides, so editing Lapis doesn't clobber Kiku. Presets for every
        // language are also per language, since their reading field differs.
        private fun prefix(p: Preset, l: Language) = if (p.everyLanguage) "${p.name}_${l.code}" else p.name
        fun sentence(p: Preset, l: Language) = stringPreferencesKey("${prefix(p, l)}_sentence")
        fun furigana(p: Preset, l: Language) = stringPreferencesKey("${prefix(p, l)}_furigana")
        fun translation(p: Preset, l: Language) = stringPreferencesKey("${prefix(p, l)}_translation")
        fun audio(p: Preset, l: Language) = stringPreferencesKey("${prefix(p, l)}_audio")
        fun word(p: Preset, l: Language) = stringPreferencesKey("${prefix(p, l)}_word")

        // Videos are per language, so the chosen source is too. Japanese keeps the old key.
        fun source(l: Language) = stringPreferencesKey(if (l == Language.JAPANESE) "source" else "source_${l.code}")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { prefs ->
        val language = Language.fromCode(prefs[Keys.language])
        val preset = presetFor(prefs, language)
        Settings(
            language = language,
            preset = preset,
            mapping = mappingFor(prefs, preset, language),
            speed = prefs[Keys.speed] ?: 1.0f,
            delayMs = prefs[Keys.delayMs] ?: 1000L,
            autoClearAfter = prefs[Keys.autoClearAfter] ?: 0,
            source = PracticeSource.fromKey(prefs[Keys.source(language)]),
            checkUpdates = prefs[Keys.checkUpdates] ?: true,
            translation = when (val code = prefs[Keys.translationLanguage]) {
                OFF -> null
                else -> Language.entries.firstOrNull { it.code == code } ?: Language.ENGLISH
            },
            theme = prefs[Keys.theme]?.takeIf { Palette.byId(it) != null } ?: Palette.MATERIAL_YOU,
            darkMode = prefs[Keys.darkMode]?.let { runCatching { DarkMode.valueOf(it) }.getOrNull() } ?: DarkMode.SYSTEM,
            maxUnknownWords = unknownLimit(prefs[Keys.maxUnknownWords] ?: 0),
            autoAdvanceSkip = prefs[Keys.autoAdvanceSkip] ?: false,
            playPattern = prefs[Keys.playPattern] ?: "",
            patternOn = prefs[Keys.patternOn] ?: false,
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
            headsetDoubleTapClear = prefs[Keys.headsetDoubleTapClear] ?: false,
            singBack = prefs[Keys.singBack] ?: true,
            soundServerUrl = prefs[Keys.soundServerUrl] ?: "",
            soundToken = prefs[Keys.soundToken] ?: "",
            soundFilter = prefs[Keys.soundFilter] ?: "",
            favoriteLanguages = prefs[Keys.favoriteLanguages].orEmpty().mapNotNull { code -> Language.entries.firstOrNull { it.code == code } }.toSet(),
        )
    }

    suspend fun setSoundFilter(id: String) = context.dataStore.edit { it[Keys.soundFilter] = id }

    suspend fun setSoundToken(token: String) = context.dataStore.edit { it[Keys.soundToken] = token }

    suspend fun setSoundServerUrl(url: String) = context.dataStore.edit { it[Keys.soundServerUrl] = url }

    suspend fun setSingBack(on: Boolean) = context.dataStore.edit { it[Keys.singBack] = on }

    suspend fun setHeadsetDoubleTapClear(clear: Boolean) = context.dataStore.edit { it[Keys.headsetDoubleTapClear] = clear }

    /** Stars or unstars a language in the language menus. */
    suspend fun toggleFavoriteLanguage(l: Language) = context.dataStore.edit {
        val now = it[Keys.favoriteLanguages].orEmpty()
        it[Keys.favoriteLanguages] = if (l.code in now) now - l.code else now + l.code
    }

    suspend fun setAutoClearAfter(plays: Int) = context.dataStore.edit { it[Keys.autoClearAfter] = plays }

    suspend fun setPlayPattern(pattern: String) = context.dataStore.edit { it[Keys.playPattern] = pattern }

    suspend fun setPatternOn(on: Boolean) = context.dataStore.edit { it[Keys.patternOn] = on }

    /** Sets the source for the current language. */
    suspend fun setSource(source: PracticeSource) = context.dataStore.edit {
        it[Keys.source(Language.fromCode(it[Keys.language]))] = source.key()
    }

    suspend fun current(): Settings = settings.first()

    /** Every preset's mapping in every language it applies to, e.g. to find all audio fields. */
    suspend fun allMappings(): List<FieldMapping> {
        val prefs = context.dataStore.data.first()
        return Language.entries.flatMap { l -> Preset.availableFor(l).map { mappingFor(prefs, it, l) } }
    }

    /** The language's chosen preset; the Japanese note types fall back to Anki Miner Note elsewhere. */
    private fun presetFor(prefs: Preferences, l: Language): Preset {
        val stored = prefs[Keys.preset(l)]?.let { runCatching { Preset.valueOf(it) }.getOrNull() }
        return stored?.takeIf { it.availableFor(l) }
            ?: if (l == Language.JAPANESE) Preset.KIKU else Preset.ANKI_MINER_NOTE
    }

    private fun mappingFor(prefs: Preferences, p: Preset, l: Language): FieldMapping {
        val d = p.defaults(l)
        return FieldMapping(
            sentence = prefs[Keys.sentence(p, l)] ?: d.sentence,
            // Only languages with readings have a reading field.
            furigana = if (l.reading == null) "" else prefs[Keys.furigana(p, l)] ?: d.furigana,
            translation = prefs[Keys.translation(p, l)] ?: d.translation,
            audio = prefs[Keys.audio(p, l)] ?: d.audio,
            word = prefs[Keys.word(p, l)] ?: d.word,
        )
    }

    /** Switches language; each language remembers its own source, so switching back resumes it. */
    suspend fun setLanguage(l: Language) = context.dataStore.edit { it[Keys.language] = l.code }

    suspend fun setPreset(l: Language, p: Preset) = context.dataStore.edit { it[Keys.preset(l)] = p.name }

    suspend fun setMapping(p: Preset, l: Language, m: FieldMapping) = context.dataStore.edit {
        it[Keys.sentence(p, l)] = m.sentence
        it[Keys.furigana(p, l)] = m.furigana
        it[Keys.translation(p, l)] = m.translation
        it[Keys.audio(p, l)] = m.audio
        it[Keys.word(p, l)] = m.word
    }

    suspend fun resetMapping(p: Preset, l: Language) = context.dataStore.edit {
        it.remove(Keys.sentence(p, l))
        it.remove(Keys.furigana(p, l))
        it.remove(Keys.translation(p, l))
        it.remove(Keys.audio(p, l))
        it.remove(Keys.word(p, l))
    }

    suspend fun setCheckUpdates(enabled: Boolean) = context.dataStore.edit { it[Keys.checkUpdates] = enabled }

    suspend fun setTranslation(l: Language?) = context.dataStore.edit { it[Keys.translationLanguage] = l?.code ?: OFF }

    suspend fun setTheme(id: String) = context.dataStore.edit { it[Keys.theme] = id }

    suspend fun setDarkMode(mode: DarkMode) = context.dataStore.edit { it[Keys.darkMode] = mode.name }

    suspend fun setMaxUnknownWords(n: Int) = context.dataStore.edit { it[Keys.maxUnknownWords] = unknownLimit(n) }

    suspend fun setAutoAdvanceSkip(skip: Boolean) = context.dataStore.edit { it[Keys.autoAdvanceSkip] = skip }

    suspend fun setOnboardingDone(done: Boolean) = context.dataStore.edit { it[Keys.onboardingDone] = done }

    suspend fun setSpeed(speed: Float) = context.dataStore.edit { it[Keys.speed] = speed }

    suspend fun setDelayMs(delayMs: Long) = context.dataStore.edit { it[Keys.delayMs] = delayMs }

    companion object {
        private const val OFF = "off"
        const val MAX_UNKNOWN_WORDS = 5
        /** n+∞: every sentence, whatever its words. */
        const val ALL_WORDS = Int.MAX_VALUE

        private fun unknownLimit(n: Int) = if (n == ALL_WORDS) ALL_WORDS else n.coerceIn(0, MAX_UNKNOWN_WORDS)
    }
}
