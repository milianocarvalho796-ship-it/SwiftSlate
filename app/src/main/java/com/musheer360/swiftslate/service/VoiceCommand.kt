package com.musheer360.swiftslate.service

import java.util.Locale

sealed interface VoiceCommand {
    data object AnalyzeScreen : VoiceCommand
    data object ReadScreen : VoiceCommand
    data class ClickControl(val label: String) : VoiceCommand
}

object VoiceCommandBridge {
    @Volatile
    var handler: ((VoiceCommand) -> Boolean)? = null

    fun submit(command: VoiceCommand): Boolean = handler?.invoke(command) ?: false
}

internal object VoiceCommandCoordinator {
    internal data class Interpretation(val command: VoiceCommand?, val awaitingUntil: Long)

    private const val COMMAND_WINDOW_MS = 8_000L
    private val clickPrefixes = listOf(
        "clique em ", "clique no ", "clique na ", "clique ",
        "clicar em ", "clicar no ", "clicar ", "toque em "
    )
    private val wakeWord = Regex("""\b(jarvis|javis|assistente)\b""")

    fun parse(text: String): VoiceCommand? {
        val normalized = text.trim().lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim('.', ',', '!', '?')
        val clickPrefix = clickPrefixes.firstOrNull { normalized.startsWith(it) }
        return when {
            normalized.matches(Regex("(analise|analisar) (a |o )?(tela|ecrã)( inteira)?( do jogo)?")) ||
                normalized.matches(Regex("(analise|analisar) (o )?jogo")) ||
                normalized.matches(Regex("(o que tem|que aparece) (na )?(tela|ecrã)( do jogo)?")) ->
                VoiceCommand.AnalyzeScreen
            normalized.matches(Regex("(leia|ler|le) (a |o )?(tela|ecrã)")) ->
                VoiceCommand.ReadScreen
            clickPrefix != null -> {
                val label = normalized.removePrefix(clickPrefix).trim()
                label.takeIf { it.isNotBlank() && it.length <= 120 }?.let { VoiceCommand.ClickControl(it) }
            }
            else -> null
        }
    }

    fun interpret(phrase: String, awaitingUntil: Long, now: Long): Interpretation {
        val text = phrase.lowercase(Locale.ROOT).trim()
        val match = wakeWord.find(text)
        if (match != null) {
            val remainder = text.removeRange(match.range).trim(' ', ',', '.', '!', '?')
            val nextDeadline = now + COMMAND_WINDOW_MS
            if (remainder.isEmpty()) return Interpretation(null, nextDeadline)
            val command = parse(remainder)
            return Interpretation(command, if (command == null) nextDeadline else 0L)
        }
        if (awaitingUntil > 0L && now <= awaitingUntil) {
            val command = parse(text)
            return Interpretation(command, if (command == null) awaitingUntil else 0L)
        }
        return Interpretation(null, awaitingUntil)
    }
}
