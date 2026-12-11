package com.fuwanime.ui.navigation

import com.fuwanime.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModeTopBarTest {
    @Test fun centreButtonNamesTheTargetMode() {
        assertEquals(R.string.mode_manga, modeTarget(reading = false))
        assertEquals(R.string.mode_anime, modeTarget(reading = true))
    }

    @Test fun switchSitsInTheBottomBarNotTheTopBar() {
        val nav = File("src/main/java/com/fuwanime/ui/navigation/FuwaNavHost.kt").readText()
        val top = File("src/main/java/com/fuwanime/ui/navigation/ModeTopBar.kt").readText()
        assertEquals(2, Regex("ModeNavButton\\(").findAll(nav).count()) // bottom bar + rail
        assertFalse(top.contains("ToggleButton"))
        assertTrue(top.contains("role = Role.Switch"))
    }

    @Test fun libraryTabIconFollowsMode() {
        assertEquals(Tab.LIBRARY.icon, tabIcon(Tab.LIBRARY, reading = false, selected = false))
        assertNotSame(Tab.LIBRARY.icon, tabIcon(Tab.LIBRARY, reading = true, selected = false))
        assertEquals(Tab.HOME.selectedIcon, tabIcon(Tab.HOME, reading = true, selected = true))
    }

    @Test fun theProfileEntryPointIsGone() {
        // This fork dropped the local profile: no avatar in the top bar, no sheet, no settings row, no route.
        val top = File("src/main/java/com/fuwanime/ui/navigation/ModeTopBar.kt").readText()
        val nav = File("src/main/java/com/fuwanime/ui/navigation/FuwaNavHost.kt").readText()
        val settings = File("src/main/java/com/fuwanime/ui/settings/SettingsScreen.kt").readText()
        assertFalse(top.contains("TopBarAvatar"))
        assertFalse(top.contains("ProfileUi"))
        assertFalse(nav.contains("ProfileSheet("))
        assertFalse(nav.contains("Routes.PROFILE"))
        assertFalse(settings.contains("onOpenProfile"))
        // The bar still carries the two remaining actions.
        assertTrue(top.contains("onSupport"))
        assertTrue(top.contains("R.string.browse_settings"))
    }

    @Test fun trakteerReplacesSearchAndSharesOneUrl() {
        val top = File("src/main/java/com/fuwanime/ui/navigation/ModeTopBar.kt").readText()
        val settings = File("src/main/java/com/fuwanime/ui/settings/SettingsScreen.kt").readText()
        assertFalse(top.contains("onSearch"))
        assertTrue(top.contains("onSupport"))
        assertFalse(settings.contains("https://trakteer.id"))
    }
}
