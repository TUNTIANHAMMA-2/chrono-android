package com.personal.cardvault

import com.personal.cardvault.ui.screens.vault.VaultCardLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PredictiveBackNavigationTest {

    @Test
    fun homeDelegatesBackToSystemPredictiveBackToHome() {
        assertNull(
            resolvePredictiveBackTarget(
                current = Destination.Home,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
    }

    @Test
    fun vaultCarouselAndGoogleWalletPredictBackToWalletStack() {
        for (mode in listOf(VaultCardLayoutMode.CAROUSEL, VaultCardLayoutMode.GOOGLE_WALLET)) {
            val target = resolvePredictiveBackTarget(
                current = Destination.Vault,
                layoutMode = mode,
                backupRestoreReturnDestination = Destination.Settings,
            )
            assertEquals(
                BackNavigationTarget(Destination.Vault, VaultCardLayoutMode.WALLET_STACK),
                target,
            )
        }
    }

    @Test
    fun vaultWalletStackAndSettingsPredictBackToHome() {
        assertEquals(
            BackNavigationTarget(Destination.Home, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.Vault,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
        assertEquals(
            BackNavigationTarget(Destination.Home, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.Settings,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
    }

    @Test
    fun subScreensPredictBackToParentDestinations() {
        assertEquals(
            BackNavigationTarget(Destination.Home, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.Edit,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
        assertEquals(
            BackNavigationTarget(Destination.Edit, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.DeleteConfirm,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
        assertEquals(
            BackNavigationTarget(Destination.Vault, VaultCardLayoutMode.CAROUSEL),
            resolvePredictiveBackTarget(
                current = Destination.CardDetail,
                layoutMode = VaultCardLayoutMode.CAROUSEL,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
        assertEquals(
            BackNavigationTarget(Destination.Vault, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.CardEdit,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
        assertEquals(
            BackNavigationTarget(Destination.Settings, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.BackupExport,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Settings,
            ),
        )
        assertEquals(
            BackNavigationTarget(Destination.Vault, VaultCardLayoutMode.WALLET_STACK),
            resolvePredictiveBackTarget(
                current = Destination.BackupRestore,
                layoutMode = VaultCardLayoutMode.WALLET_STACK,
                backupRestoreReturnDestination = Destination.Vault,
            ),
        )
    }
}
