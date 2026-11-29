package io.legado.app.ui.theme

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.feature.settings.search.SettingsSearchCatalog
import io.legado.app.ui.config.themeConfig.ThemeConfigIntent
import io.legado.app.ui.config.themeConfig.ThemeConfigScreen
import io.legado.app.ui.config.themeConfig.ThemeConfigUiState
import io.legado.app.ui.widget.components.ActionItem
import io.legado.app.ui.widget.components.AdaptiveSwitch
import io.legado.app.ui.widget.components.AppSlider
import io.legado.app.ui.widget.components.AppVerticalSlider
import io.legado.app.ui.widget.components.FloatingBottomBar
import io.legado.app.ui.widget.components.FloatingBottomBarItem
import io.legado.app.ui.widget.components.SelectionBottomBar
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.liquidglass.LiquidGlassPill
import io.legado.app.ui.widget.components.liquidglass.LiquidGlassShapes
import io.legado.app.ui.widget.components.liquidglass.LiquidGlassSurface
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.AppTabRow
import io.legado.app.ui.widget.components.text.AppText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class LiquidGlassThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun resolverAlwaysSelectsLiquidGlassAndEnablesFloatingBottomBar() {
        assertEquals(
            ComposeEngine.LiquidGlass,
            ThemeResolver.resolveComposeEngine(ThemeResolver.COMPOSE_ENGINE_LIQUID_GLASS),
        )
        assertEquals(
            ComposeEngine.LiquidGlass,
            ThemeResolver.resolveComposeEngine("LIQUIDGLASS"),
        )
        assertTrue(
            ThemeResolver.useFloatingBottomBar(ComposeEngine.LiquidGlass, preference = false),
        )
        assertTrue(
            ThemeResolver.useFloatingBottomBar(ComposeEngine.LiquidGlass, preference = true),
        )
    }

    @Test
    fun opticalConfigHonorsSdkVersionStrengthAndPowerSaveMode() {
        val defaultTheme = ThemeSettings()
        val api35 = LiquidGlassConfig.from(
            themeSettings = defaultTheme,
            isDark = false,
            accentColor = Color(0xFF007AFF),
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        )
        assertTrue(api35.opticalSupported)
        assertTrue(api35.lensEnabled)
        assertTrue(api35.chromaticAberrationEnabled)
        assertTrue(api35.ambientMotionEnabled)
        assertEquals(0.65f, api35.refractionFactor, 0.001f)
        assertTrue(
            "Floating capsule lens height should stay concentrated in the 8-14dp outer rim",
            api35.floatingBarLensHeight.value in 8f..14f,
        )
        assertTrue(
            "Liquid pill lens height should leave the central icon+label flat and distortion-free",
            api35.pillLensHeight.value in 7f..11f,
        )
        assertEquals(Color(0xFF34C759), api35.switchCheckedTrackColor)

        val powerSave = LiquidGlassConfig.from(
            themeSettings = defaultTheme.copy(liquidGlassPowerSaveMode = true),
            isDark = true,
            accentColor = Color(0xFF0A84FF),
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        )
        assertTrue(powerSave.opticalSupported)
        assertTrue(powerSave.lensEnabled)
        assertFalse(powerSave.chromaticAberrationEnabled)
        assertFalse(powerSave.ambientMotionEnabled)
        assertEquals(Color(0xFF30D158), powerSave.switchCheckedTrackColor)

        val zeroStrength = LiquidGlassConfig.from(
            themeSettings = defaultTheme.copy(liquidGlassRefractionStrength = 0),
            isDark = false,
            accentColor = Color(0xFF007AFF),
            sdkInt = Build.VERSION_CODES.TIRAMISU,
        )
        assertEquals(0f, zeroStrength.refractionFactor, 0.001f)
        assertFalse(zeroStrength.lensEnabled)
        assertFalse(zeroStrength.chromaticAberrationEnabled)

        val api32Fallback = LiquidGlassConfig.from(
            themeSettings = defaultTheme,
            isDark = true,
            accentColor = Color(0xFF0A84FF),
            sdkInt = Build.VERSION_CODES.S_V2,
        )
        assertFalse(api32Fallback.opticalSupported)
        assertEquals(0f, api32Fallback.refractionFactor, 0.001f)
        assertFalse(api32Fallback.lensEnabled)
        assertFalse(api32Fallback.chromaticAberrationEnabled)
        assertTrue(
            "Fallback tint must maintain high legibility opacity below Android 13",
            api32Fallback.floatingSurfaceTint.alpha >= 0.80f,
        )
    }

    @Test
    fun appThemeAppliesApplePaletteAndCustomPaletteAndLeavesMaterialUntouched() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val configuration = mutableStateOf(
            AppUiConfiguration(
                appShell = AppShellSettings(
                    composeEngine = ThemeResolver.COMPOSE_ENGINE_LIQUID_GLASS,
                    themeMode = "1",
                ),
                theme = ThemeSettings(liquidGlassUseApplePalette = true),
            ),
        )
        var observedEngine = ComposeEngine.Material
        var observedPrimary = Color.Unspecified
        var observedBackground = Color.Unspecified
        var observedConfig: LiquidGlassConfig? = null

        compose.setContent {
            AppTheme(configuration.value, applyBackground = false) {
                val engine = LegadoTheme.composeEngine
                val primary = MaterialTheme.colorScheme.primary
                val background = MaterialTheme.colorScheme.background
                val glassConfig = currentLiquidGlassConfig
                SideEffect {
                    observedEngine = engine
                    observedPrimary = primary
                    observedBackground = background
                    observedConfig = glassConfig
                }
            }
        }

        compose.runOnIdle {
            assertEquals(ComposeEngine.LiquidGlass, observedEngine)
            assertEquals(Color(0xFF007AFF), observedPrimary)
            assertNotNull(observedConfig)
            assertFalse(observedConfig!!.isDark)
        }

        // Switch to dark pure-black OLED mode with Apple palette.
        configuration.value = configuration.value.copy(
            appShell = configuration.value.appShell.copy(themeMode = "2"),
            theme = configuration.value.theme.copy(isPureBlack = true),
        )
        compose.runOnIdle {
            assertEquals(Color(0xFF0A84FF), observedPrimary)
            assertEquals(Color.Black, observedBackground)
            assertTrue(observedConfig!!.isDark)
            assertTrue(observedConfig!!.isPureBlack)
        }

        // Disable Apple palette -> custom theme seed takes over.
        val customSeed = 0xFF7B2CBF.toInt()
        configuration.value = configuration.value.copy(
            appShell = configuration.value.appShell.copy(themeMode = "1"),
            theme = configuration.value.theme.copy(
                liquidGlassUseApplePalette = false,
                appTheme = "12",
                enableDeepPersonalization = true,
                themeColor = customSeed,
            ),
        )
        compose.runOnIdle {
            assertEquals(Color(customSeed), observedPrimary)
            assertFalse(observedConfig!!.useApplePalette)
            assertEquals(Color(customSeed), observedConfig!!.switchCheckedTrackColor)
        }

        // Switch back to Material -> LocalLiquidGlassConfig clears to null.
        configuration.value = AppUiConfiguration(
            appShell = AppShellSettings(composeEngine = "material"),
        )
        compose.runOnIdle {
            assertEquals(ComposeEngine.Material, observedEngine)
            assertNull(observedConfig)
        }
    }

    @Test
    fun themeConfigScreenExposesLiquidGlassSettingsAndPersistsToggles() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val app = RuntimeEnvironment.getApplication()
        var themeState by mutableStateOf(ThemeSettings())
        val shellState = AppShellSettings(
            composeEngine = ThemeResolver.COMPOSE_ENGINE_LIQUID_GLASS,
        )

        compose.setContent {
            val config = AppUiConfiguration(appShell = shellState, theme = themeState)
            AppTheme(config, applyBackground = false) {
                ThemeConfigScreen(
                    state = ThemeConfigUiState(
                        appShell = shellState,
                        theme = themeState,
                    ),
                    onIntent = { intent ->
                        if (intent is ThemeConfigIntent.UpdateTheme) {
                            themeState = intent.transform(themeState)
                        }
                    },
                    onBackClick = {},
                    onNavigateToCustomTheme = {},
                    onNavigateToThemeManage = {},
                )
            }
        }

        val applePaletteRow = hasAnyAncestor(hasTestTag("setting:theme.liquid_glass_apple_palette"))
        val powerSaveRow = hasAnyAncestor(hasTestTag("setting:theme.liquid_glass_power_save"))
        val ambientRow = hasAnyAncestor(hasTestTag("setting:theme.liquid_glass_ambient_background"))
        val strengthRow = hasAnyAncestor(hasTestTag("setting:theme.liquid_glass_refraction_strength"))

        compose.onNode(hasText(app.getString(R.string.liquid_glass_apple_palette)) and applePaletteRow)
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOn()
            .performClick()

        compose.runOnIdle {
            assertFalse(themeState.liquidGlassUseApplePalette)
        }

        compose.onNode(hasText(app.getString(R.string.liquid_glass_refraction_strength)) and strengthRow)
            .performScrollTo()
            .assertIsDisplayed()

        compose.onNode(hasText(app.getString(R.string.liquid_glass_power_save)) and powerSaveRow)
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()

        compose.runOnIdle {
            assertTrue(themeState.liquidGlassPowerSaveMode)
        }

        compose.onNode(hasText(app.getString(R.string.liquid_glass_ambient_background)) and ambientRow)
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOn()
            .performClick()

        compose.runOnIdle {
            assertFalse(themeState.liquidGlassAmbientBackground)
        }

        listOf(
            "theme.liquid_glass_apple_palette",
            "theme.liquid_glass_refraction_strength",
            "theme.liquid_glass_power_save",
            "theme.liquid_glass_ambient_background",
        ).forEach { id ->
            val item = SettingsSearchCatalog.find(id)
            assertNotNull("Missing SettingsSearchCatalog entry for $id", item)
            assertEquals("theme.compose_engine", item!!.parentId)
        }
    }

    @Test
    fun liquidGlassComponentsRenderAndDispatchInteractions() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        var selectedBottomTab by mutableIntStateOf(0)
        var selectedCategoryTab by mutableIntStateOf(0)
        var switchChecked by mutableStateOf(false)
        var sliderValue by mutableFloatStateOf(0.4f)
        var deleteClicked by mutableStateOf(false)

        compose.setContent {
            AppTheme(
                AppUiConfiguration(
                    appShell = AppShellSettings(
                        composeEngine = ThemeResolver.COMPOSE_ENGINE_LIQUID_GLASS,
                    ),
                ),
                applyBackground = true,
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    AppTabRow(
                        tabTitles = listOf("Unread", "Qidian", "Fanqie"),
                        selectedTabIndex = selectedCategoryTab,
                        onTabSelected = { selectedCategoryTab = it },
                    )
                    GlassCard(onClick = {}) {
                        AppText("Glass Dashboard Card")
                    }
                    SplicedColumnGroup(title = "Glass Group") {
                        SwitchSettingItem(
                            title = "Glass Switch Row",
                            checked = switchChecked,
                            onCheckedChange = { switchChecked = it },
                        )
                    }
                    AdaptiveSwitch(
                        checked = switchChecked,
                        onCheckedChange = { switchChecked = it },
                        modifier = Modifier.semantics { contentDescription = "standalone_switch" },
                    )
                    AppSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                    )
                    AppVerticalSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        height = 96.dp,
                    )
                    LiquidGlassSurface(
                        backdrop = null,
                        tier = LiquidGlassTier.Regular,
                        shape = LiquidGlassShapes.concentric(LiquidGlassShapes.SheetOuterRadius, 12.dp),
                    ) {
                        AppText("Unified Liquid Surface")
                    }
                    LiquidGlassPill(
                        backdrop = null,
                        tier = LiquidGlassTier.Subtle,
                    ) {
                        AppText("Unified Liquid Pill")
                    }
                    FloatingBottomBar(
                        selectedIndex = { selectedBottomTab },
                        onSelected = { selectedBottomTab = it },
                        backdrop = null,
                        tabsCount = 4,
                        isBlurEnabled = true,
                    ) {
                        FloatingBottomBarItem(onClick = { selectedBottomTab = 0 }) {
                            Icon(Icons.Default.Home, contentDescription = "Home")
                        }
                        FloatingBottomBarItem(onClick = { selectedBottomTab = 1 }) {
                            Icon(Icons.Default.Book, contentDescription = "Bookshelf")
                        }
                        FloatingBottomBarItem(onClick = { selectedBottomTab = 2 }) {
                            Icon(Icons.Default.Explore, contentDescription = "Explore")
                        }
                        FloatingBottomBarItem(onClick = { selectedBottomTab = 3 }) {
                            Icon(Icons.Default.Person, contentDescription = "My")
                        }
                    }
                    SelectionBottomBar(
                        onSelectAll = {},
                        onSelectInvert = {},
                        primaryAction = ActionItem(
                            text = "Delete Selected",
                            icon = Icons.Default.Delete,
                            onClick = { deleteClicked = true },
                        ),
                        secondaryActions = emptyList(),
                    )
                }
            }
        }

        compose.onNodeWithText("Glass Dashboard Card").assertIsDisplayed()
        compose.onNodeWithText("Qidian").performClick()
        compose.runOnIdle { assertEquals(1, selectedCategoryTab) }

        compose.onNodeWithContentDescription("standalone_switch").performClick()
        compose.runOnIdle { assertTrue(switchChecked) }

        compose.onNodeWithText("Unified Liquid Surface").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Unified Liquid Pill").performScrollTo().assertIsDisplayed()

        compose.onNodeWithContentDescription("Explore").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(2, selectedBottomTab) }

        compose.onNodeWithContentDescription("Delete Selected").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(deleteClicked) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class LiquidGlassApi32FallbackTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun rendersGracefulFrostedFallbackOnAndroid12WithoutCrashing() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        var observedConfig: LiquidGlassConfig? = null
        var selectedTab by mutableIntStateOf(0)

        compose.setContent {
            AppTheme(
                AppUiConfiguration(
                    appShell = AppShellSettings(
                        composeEngine = ThemeResolver.COMPOSE_ENGINE_LIQUID_GLASS,
                        themeMode = "2",
                    ),
                ),
                applyBackground = true,
            ) {
                val cfg = currentLiquidGlassConfig
                SideEffect { observedConfig = cfg }
                Column {
                    GlassCard { AppText("API 32 Frosted Card") }
                    FloatingBottomBar(
                        selectedIndex = { selectedTab },
                        onSelected = { selectedTab = it },
                        backdrop = null,
                        tabsCount = 2,
                        isBlurEnabled = true,
                    ) {
                        FloatingBottomBarItem(onClick = { selectedTab = 0 }) {
                            Icon(Icons.Default.Home, contentDescription = "Home32")
                        }
                        FloatingBottomBarItem(onClick = { selectedTab = 1 }) {
                            Icon(Icons.Default.Book, contentDescription = "Books32")
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("API 32 Frosted Card").assertIsDisplayed()
        compose.onNodeWithContentDescription("Books32").performClick()
        compose.runOnIdle {
            assertNotNull(observedConfig)
            assertFalse(observedConfig!!.opticalSupported)
            assertFalse(observedConfig!!.lensEnabled)
            assertEquals(1, selectedTab)
        }
    }
}
