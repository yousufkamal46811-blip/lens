package com.iqoo.lensdot

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.iqoo.lensdot.ui.theme.AmberContainer
import com.iqoo.lensdot.ui.theme.AmberWarn
import com.iqoo.lensdot.ui.theme.CyanBright
import com.iqoo.lensdot.ui.theme.CyanContainer
import com.iqoo.lensdot.ui.theme.CyanPrimary
import com.iqoo.lensdot.ui.theme.EmeraldContainer
import com.iqoo.lensdot.ui.theme.EmeraldOk
import com.iqoo.lensdot.ui.theme.ObsidianBg
import com.iqoo.lensdot.ui.theme.ObsidianBorder
import com.iqoo.lensdot.ui.theme.ObsidianSurface
import com.iqoo.lensdot.ui.theme.ObsidianSurfaceHigh
import com.iqoo.lensdot.ui.theme.OnCyan
import com.iqoo.lensdot.ui.theme.QuickLensDotTheme
import com.iqoo.lensdot.ui.theme.TextPrimary
import com.iqoo.lensdot.ui.theme.TextSecondary
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            QuickLensDotTheme {
                Scaffold(
                    containerColor = ObsidianBg,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0)
                ) { innerPadding ->
                    DashboardScreen(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}

private data class SetupStatus(
    val accessibilityReady: Boolean,
    val overlayReady: Boolean,
    val batteryUnrestricted: Boolean,
    val isAssistant: Boolean
)

@Composable
private fun DashboardScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var status by remember { mutableStateOf(readSetupStatus(context)) }
    var dotEnabled by remember { mutableStateOf(Prefs.isDotEnabled(context)) }
    var dotSizeDp by remember { mutableIntStateOf(Prefs.getDotSizeDp(context)) }
    var dotOpacity by remember { mutableFloatStateOf(Prefs.getDotOpacity(context)) }
    var primaryAction by remember { mutableStateOf(Prefs.getPrimaryAction(context)) }
    var longPressAlt by remember { mutableStateOf(Prefs.isLongPressAltModeEnabled(context)) }
    var defaultLang by remember { mutableStateOf(Prefs.getDefaultTargetLang(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                status = readSetupStatus(context)
                dotEnabled = Prefs.isDotEnabled(context)
                if (status.accessibilityReady) {
                    QuickAccessibilityService.refreshDotFromPrefs()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0C1520), ObsidianBg, Color(0xFF070A0E))
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // Hero Header
            HeaderBanner(isServiceReady = status.accessibilityReady)

            // 1. Setup Status Card
            SectionCard(
                icon = Icons.Rounded.AccessibilityNew,
                title = "সেটআপ স্ট্যাটাস",
                subtitle = "iQOO (OriginOS) পারমিশন ও ব্যাকগ্রাউন্ড সেটিংস"
            ) {
                StatusActionRow(
                    icon = Icons.Rounded.AccessibilityNew,
                    title = "অ্যাক্সেসিবিলিটি সার্ভিস",
                    description = "স্ক্রিনশট নেওয়া ও ভাসমান বিন্দু চালানোর জন্য জরুরি",
                    isReady = status.accessibilityReady,
                    tag = "setup_accessibility_row",
                    onClick = { openAccessibilitySettings(context) }
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))
                StatusActionRow(
                    icon = Icons.Rounded.Layers,
                    title = "স্ক্রিন ওভারলে অনুমতি",
                    description = "অন্য অ্যাপের উপরে বিন্দু ও অনুবাদ দেখানোর অনুমতি",
                    isReady = status.overlayReady,
                    tag = "setup_overlay_row",
                    onClick = { openOverlaySettings(context) }
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))
                StatusActionRow(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "ব্যাটারি অপ্টিমাইজেশন বন্ধ",
                    description = "OriginOS-এ সার্ভিস বন্ধ হওয়া ঠেকাতে Unrestricted করুন",
                    isReady = status.batteryUnrestricted,
                    tag = "setup_battery_row",
                    onClick = { openBatteryOptimizationSettings(context) }
                )
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))
                StatusActionRow(
                    icon = Icons.Rounded.TouchApp,
                    title = "ডিফল্ট ডিজিটাল অ্যাসিস্ট্যান্ট (ঐচ্ছিক)",
                    description = "হোম বাটন চেপে ধরেও কুইক স্ক্যান চালু করতে পারেন",
                    isReady = status.isAssistant,
                    isOptional = true,
                    tag = "setup_assistant_row",
                    onClick = { openAssistantSettings(context) }
                )
            }

            // 2. Mode Selection Card
            SectionCard(
                icon = Icons.Rounded.Translate,
                title = "বিন্দুর মোড নির্বাচন",
                subtitle = "বিন্দুতে ১ বার টিপ দিলে কী খুলবে?"
            ) {
                ModeOptionTile(
                    selected = primaryAction == ActionMode.GOOGLE_LENS,
                    title = "সরাসরি Google Lens (লসলেস ফুল-রেজোলিউশন - ঘোলা ছবির জন্য সেরা)",
                    subtitle = "PNG কোয়ালিটিতে সরাসরি Lens-এ পাঠায়, গ্যালারি ভরে না",
                    tag = "mode_google_lens",
                    onClick = {
                        primaryAction = ActionMode.GOOGLE_LENS
                        Prefs.setPrimaryAction(context, ActionMode.GOOGLE_LENS)
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                ModeOptionTile(
                    selected = primaryAction == ActionMode.BUILTIN_OVERLAY,
                    title = "অ্যাপের নিজস্ব কুইক অনুবাদ (জুম-স্ক্যান ও আংশিক কপি)",
                    subtitle = "৫x জুম, ২x ঘোলা স্ক্যান, বাংলা ⇄ English ⇄ মূল ও আংশিক কপি",
                    tag = "mode_builtin_overlay",
                    onClick = {
                        primaryAction = ActionMode.BUILTIN_OVERLAY
                        Prefs.setPrimaryAction(context, ActionMode.BUILTIN_OVERLAY)
                    }
                )

                HorizontalDivider(
                    color = ObsidianBorder.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable {
                            val next = !longPressAlt
                            longPressAlt = next
                            Prefs.setLongPressAltModeEnabled(context, next)
                        }
                        .testTag("long_press_alt_switch_row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "বিন্দু চেপে ধরলে (Long-Press) অপর মোডটি চালু করুন",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextPrimary
                        )
                        Text(
                            text = "৪৮০ms হোল্ড করলেই হালকা ভাইব্রেশন সহ বিকল্প মোড খুলবে",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = longPressAlt,
                        onCheckedChange = {
                            longPressAlt = it
                            Prefs.setLongPressAltModeEnabled(context, it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnCyan,
                            checkedTrackColor = CyanPrimary
                        ),
                        modifier = Modifier.testTag("long_press_alt_switch")
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "ইন-অ্যাপ মোডের ডিফল্ট ভাষা",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LangChip(
                        label = "বাংলা",
                        selected = defaultLang == LangMode.BN,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("default_lang_bn"),
                        onClick = {
                            defaultLang = LangMode.BN
                            Prefs.setDefaultTargetLang(context, LangMode.BN)
                        }
                    )
                    LangChip(
                        label = "English",
                        selected = defaultLang == LangMode.EN,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("default_lang_en"),
                        onClick = {
                            defaultLang = LangMode.EN
                            Prefs.setDefaultTargetLang(context, LangMode.EN)
                        }
                    )
                }
            }

            // 3. Floating Dot Settings Card
            SectionCard(
                icon = Icons.Rounded.Tune,
                title = "ভাসমান বিন্দু সেটিংস",
                subtitle = "বিন্দু ২ সেকেন্ড পর আপনা-আপনি কিনারায় সরে গিয়ে হালকা হয়ে যায়"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            val next = !dotEnabled
                            dotEnabled = next
                            Prefs.setDotEnabled(context, next)
                            QuickAccessibilityService.refreshDotFromPrefs()
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ভাসমান এডজ বিন্দু চালু রাখুন",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = "সর্বদা একটিই সূক্ষ্ম বিন্দু স্ক্রিনের কিনারায় থাকবে",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Switch(
                        checked = dotEnabled,
                        onCheckedChange = {
                            dotEnabled = it
                            Prefs.setDotEnabled(context, it)
                            QuickAccessibilityService.refreshDotFromPrefs()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnCyan,
                            checkedTrackColor = CyanPrimary
                        ),
                        modifier = Modifier.testTag("dot_enabled_switch")
                    )
                }

                // Live Preview strip mimicking phone right edge
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0A111A))
                        .border(1.dp, ObsidianBorder, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text(
                        text = "লাইভ প্রিভিউ (${dotSizeDp}dp • ${(dotOpacity * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 14.dp)
                    )
                    Canvas(
                        modifier = Modifier
                            .size(44.dp)
                            .padding(end = 2.dp)
                    ) {
                        val radiusPx = (dotSizeDp.dp.toPx() / 2f)
                        val cx = size.width - radiusPx + 1.dp.toPx()
                        val cy = size.height / 2f
                        drawCircle(
                            color = Color(0xFF090D12).copy(alpha = dotOpacity * 0.45f),
                            radius = radiusPx + 2.5.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = CyanPrimary.copy(alpha = dotOpacity),
                            radius = radiusPx,
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = (dotOpacity * 0.85f).coerceAtMost(1f)),
                            radius = (radiusPx - 0.8.dp.toPx()).coerceAtLeast(1f),
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.2.dp.toPx())
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                SliderLabelRow(
                    title = "বিন্দুর আকার (8dp - 24dp)",
                    valueText = "${dotSizeDp}dp"
                )
                Slider(
                    value = dotSizeDp.toFloat(),
                    onValueChange = { raw ->
                        val v = raw.roundToInt().coerceIn(8, 24)
                        dotSizeDp = v
                        Prefs.setDotSizeDp(context, v)
                        FloatingDotManager.refreshLiveSettings(context)
                    },
                    valueRange = 8f..24f,
                    steps = 15,
                    colors = SliderDefaults.colors(
                        thumbColor = CyanPrimary,
                        activeTrackColor = CyanPrimary,
                        inactiveTrackColor = ObsidianSurfaceHigh
                    ),
                    modifier = Modifier.testTag("dot_size_slider")
                )

                SliderLabelRow(
                    title = "বিন্দুর স্বচ্ছতা (20% - 90%)",
                    valueText = "${(dotOpacity * 100).roundToInt()}%"
                )
                Slider(
                    value = dotOpacity,
                    onValueChange = { raw ->
                        val v = raw.coerceIn(0.18f, 0.90f)
                        dotOpacity = v
                        Prefs.setDotOpacity(context, v)
                        FloatingDotManager.refreshLiveSettings(context)
                    },
                    valueRange = 0.20f..0.90f,
                    colors = SliderDefaults.colors(
                        thumbColor = CyanPrimary,
                        activeTrackColor = CyanPrimary,
                        inactiveTrackColor = ObsidianSurfaceHigh
                    ),
                    modifier = Modifier.testTag("dot_opacity_slider")
                )
            }

            // 4. Test Button
            Button(
                onClick = {
                    val triggered = QuickAccessibilityService.triggerPrimaryActionNow()
                    if (!triggered) {
                        Toast.makeText(
                            context,
                            "প্রথমে অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন",
                            Toast.LENGTH_SHORT
                        ).show()
                        openAccessibilitySettings(context)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanPrimary,
                    contentColor = OnCyan
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("test_now_button")
            ) {
                Text(
                    text = "🌐 এখনই পরীক্ষা করুন",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun HeaderBanner(isServiceReady: Boolean) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = ObsidianSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, ObsidianBorder, RoundedCornerShape(22.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_app_logo),
                contentDescription = "Quick Lens Dot Logo",
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Quick Lens Dot",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "লসলেস Google Lens ও ঘোলা লেখা অনুবাদ",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isServiceReady) EmeraldContainer else AmberContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Circle,
                        contentDescription = null,
                        tint = if (isServiceReady) EmeraldOk else AmberWarn,
                        modifier = Modifier.size(8.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isServiceReady) "সক্রিয়" else "অপেক্ষায়",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isServiceReady) EmeraldOk else AmberWarn
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ObsidianSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, ObsidianBorder, RoundedCornerShape(20.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(CyanContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = CyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Text(text = subtitle, style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun StatusActionRow(
    icon: ImageVector,
    title: String,
    description: String,
    isReady: Boolean,
    tag: String,
    isOptional: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isReady) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = if (isReady) "চালু আছে" else "সেটআপ প্রয়োজন",
            tint = when {
                isReady -> EmeraldOk
                isOptional -> TextSecondary
                else -> AmberWarn
            },
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = TextPrimary
            )
            Text(
                text = description,
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = "সেটিংস খুলুন",
            tint = CyanBright,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun ModeOptionTile(
    selected: Boolean,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit
) {
    val bg = if (selected) CyanContainer.copy(alpha = 0.72f) else ObsidianSurfaceHigh
    val border = if (selected) CyanPrimary else ObsidianBorder

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) CyanPrimary else TextSecondary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) Color(0xFFE0F7FF) else TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun LangChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) CyanPrimary else ObsidianSurfaceHigh)
            .border(
                1.dp,
                if (selected) CyanPrimary else ObsidianBorder,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) OnCyan else TextPrimary
        )
    }
}

@Composable
private fun SliderLabelRow(title: String, valueText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.labelLarge)
        Text(
            text = valueText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = CyanBright
        )
    }
}

private fun readSetupStatus(context: Context): SetupStatus = SetupStatus(
    accessibilityReady = Prefs.isAccessibilityEnabled(context),
    overlayReady = Prefs.canDrawOverlays(context),
    batteryUnrestricted = Prefs.isIgnoringBatteryOptimizations(context),
    isAssistant = Prefs.isDefaultAssistant(context)
)

private fun openAccessibilitySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    } catch (_: Throwable) {
        Toast.makeText(context, "অ্যাক্সেসিবিলিটি সেটিংস খোলা যায়নি", Toast.LENGTH_SHORT).show()
    }
}

private fun openOverlaySettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        context.startActivity(intent)
    } catch (_: Throwable) {
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        } catch (_: Throwable) {
            Toast.makeText(context, "ওভারলে সেটিংস খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }
}

@SuppressLint("BatteryLife")
private fun openBatteryOptimizationSettings(context: Context) {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    try {
        if (pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
        } else {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    } catch (_: Throwable) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) {
            Toast.makeText(context, "ব্যাটারি সেটিংস খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun openAssistantSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    } catch (_: Throwable) {
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: Throwable) {
            Toast.makeText(context, "অ্যাসিস্ট্যান্ট সেটিংস খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }
}
