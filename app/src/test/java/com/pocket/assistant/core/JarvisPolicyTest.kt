package com.pocket.assistant.core

import org.junit.Assert.*
import org.junit.Test

class JarvisPolicyTest {
    @Test fun messageRequiresApprovalExactPackageAndVerifiedRecipient() {
        assertFalse(MessagePolicy.canSend(false, "com.instagram.android", "com.instagram.android", true))
        assertFalse(MessagePolicy.canSend(true, "com.instagram.android", "com.whatsapp", true))
        assertFalse(MessagePolicy.canSend(true, "com.instagram.android", "com.instagram.android", false))
        assertTrue(MessagePolicy.canSend(true, "com.instagram.android", "com.instagram.android", true))
    }
    @Test fun recipientCannotMatchSubstringOrEmptyName() {
        assertTrue(MessagePolicy.recipientMatches("@Alex", " alex "))
        assertFalse(MessagePolicy.recipientMatches("Alex", "Alexandra"))
        assertFalse(MessagePolicy.recipientMatches("", ""))
    }
    @Test fun fuzzyAppSelectionRejectsTiesAndShortQueries() {
        assertEquals("Instagram", AppNameMatcher.uniqueMatch("instagrem", listOf("Instagram", "YouTube")))
        assertNull(AppNameMatcher.uniqueMatch("abcd", listOf("abce", "abcf")))
        assertNull(AppNameMatcher.uniqueMatch("abc", listOf("abcd")))
    }
    @Test fun everyCategoryFitsAlongsideThePersonalityWithoutTruncation() {
        val card = AbilityCard.render(true, true, false, 200)
        val fitted = PromptBudget.fit("What can you do?", "p".repeat(850) + "\n\n" + card)
        assertTrue(fitted.system.endsWith(card))
        assertFalse(fitted.system.contains("Earlier context shortened"))
        assertTrue(fitted.system.contains("6 Memory/evolution"))
    }
    @Test fun sourceUpdatesCannotEditCredentialsWorkflowsOrTraversalPaths() {
        assertTrue(EvolutionPolicy.allowedPath("app/src/main/java/com/pocket/assistant/core/AbilityCard.kt"))
        assertFalse(EvolutionPolicy.allowedPath("app/src/main/../../secret.kt"))
        assertFalse(EvolutionPolicy.allowedPath(".github/workflows/build-apk.yml"))
        assertFalse(EvolutionPolicy.allowedPath("app/src/main/AndroidManifest.xml"))
    }
    @Test fun artifactRequiresSuccessfulCompletedBuildOfApprovedCommit() {
        assertTrue(EvolutionPolicy.verifiedBuild("completed", "success", "abc", "abc"))
        assertFalse(EvolutionPolicy.verifiedBuild("in_progress", "success", "abc", "abc"))
        assertFalse(EvolutionPolicy.verifiedBuild("completed", "failure", "abc", "abc"))
        assertFalse(EvolutionPolicy.verifiedBuild("completed", "success", "old", "approved"))
    }
    @Test fun apkUpdatePreservesIdentityAndRequiresHigherVersionMatchingSignature() {
        assertTrue(EvolutionPolicy.updateAllowed("com.pocket.assistant", "com.pocket.assistant", 24, 23, true))
        assertFalse(EvolutionPolicy.updateAllowed("different", "com.pocket.assistant", 24, 23, true))
        assertFalse(EvolutionPolicy.updateAllowed("com.pocket.assistant", "com.pocket.assistant", 24, 23, false))
        assertFalse(EvolutionPolicy.updateAllowed("com.pocket.assistant", "com.pocket.assistant", 23, 23, true))
        assertFalse(EvolutionPolicy.updateAllowed("com.pocket.assistant", "com.pocket.assistant", 22, 23, true))
    }
    @Test fun protocolsNeverSilentlySendMessages() {
        assertEquals(listOf(Command.MusicPause, Command.Volume(VolumeAction.MUTE)), ProtocolRules.commands("Stealth"))
        assertTrue(ProtocolRules.commands("unknown").isEmpty())
        assertTrue(ProtocolRules.names.all { name -> ProtocolRules.commands(name).none { it is Command.Message || it is Command.Call } })
    }
}
