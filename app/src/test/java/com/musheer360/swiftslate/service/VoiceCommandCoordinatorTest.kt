package com.musheer360.swiftslate.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandCoordinatorTest {
    @Test
    fun parsesScreenAnalysisAndReadCommands() {
        assertEquals(VoiceCommand.AnalyzeScreen, VoiceCommandCoordinator.parse("analisar a tela inteira"))
        assertEquals(VoiceCommand.AnalyzeScreen, VoiceCommandCoordinator.parse("analisar a tela do jogo"))
        assertEquals(VoiceCommand.AnalyzeScreen, VoiceCommandCoordinator.parse("analisar o ecrã"))
        assertEquals(VoiceCommand.ReadScreen, VoiceCommandCoordinator.parse("ler a tela"))
        assertEquals(VoiceCommand.ReadScreen, VoiceCommandCoordinator.parse("ler o ecrã"))
    }

    @Test
    fun clickRequiresASpecificNonBlankLabel() {
        assertEquals(
            VoiceCommand.ClickControl("enviar"),
            VoiceCommandCoordinator.parse("clique em Enviar")
        )
        assertNull(VoiceCommandCoordinator.parse("clique "))
    }

    @Test
    fun ignoresUnrecognizedCommandsAndOverlongLabels() {
        assertNull(VoiceCommandCoordinator.parse("abrir configurações"))
        assertNull(VoiceCommandCoordinator.parse("clicar " + "x".repeat(121)))
    }

    @Test
    fun keepsWakeWordWindowOpenUntilACommandIsRecognized() {
        val wake = VoiceCommandCoordinator.interpret("Jarvis", 0L, 100L)
        assertNull(wake.command)
        assertEquals(8_100L, wake.awaitingUntil)

        val filler = VoiceCommandCoordinator.interpret("hum", wake.awaitingUntil, 200L)
        assertNull(filler.command)
        assertEquals(wake.awaitingUntil, filler.awaitingUntil)

        val command = VoiceCommandCoordinator.interpret("clique em Enviar", filler.awaitingUntil, 300L)
        assertEquals(VoiceCommand.ClickControl("enviar"), command.command)
        assertEquals(0L, command.awaitingUntil)
    }

    @Test
    fun recognizesWakeWordAndCommandInOnePhrase() {
        assertEquals(
            VoiceCommand.ReadScreen,
            VoiceCommandCoordinator.interpret("Jarvis, ler a tela", 0L, 100L).command
        )
    }
}
