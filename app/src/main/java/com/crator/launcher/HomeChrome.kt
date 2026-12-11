@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package com.crator.launcher

import android.app.role.RoleManager
import android.content.Intent
import android.provider.AlarmClock
import android.widget.Toast
import androidx.compose.ui.graphics.asComposePath
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun isDefaultHome(activity: MainActivity, resumed: Boolean): Boolean {
    return remember(resumed) {
        val rm = activity.getSystemService(RoleManager::class.java)
        rm == null || !rm.isRoleAvailable(RoleManager.ROLE_HOME) || rm.isRoleHeld(RoleManager.ROLE_HOME)
    }
}

@Composable
internal fun DefaultBanner(activity: MainActivity, onDismiss: () -> Unit) {
    Row(
        Modifier
            .statusBarsPadding()
            .padding(16.dp, 8.dp)
            .fillMaxWidth()
            .shadow(24.dp, RoundedCornerShape(24.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .smokedGlass(RoundedCornerShape(24.dp), alpha = 0.72f)
            .clickable { onDismiss(); activity.requestHomeRole() }
            .pointerInput(Unit) {
                var t = 0f
                detectVerticalDragGestures(onDragStart = { t = 0f }, onDragEnd = { if (t < -30) onDismiss() }) { c, dy -> t += dy; c.consume() }
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Κάνε το Crator αρχική οθόνη", color = Smoke.pearl, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Πάτα εδώ ή αργότερα από τις Ρυθμίσεις", color = Smoke.mist, fontSize = 12.sp)
        }
    }
}

fun Modifier.pageEffect(state: PagerState, page: Int, effect: PageEffect): Modifier = graphicsLayer {
    val o = (state.currentPage - page) + state.currentPageOffsetFraction
    val a = abs(o).coerceIn(0f, 1f)
    val w = size.width
    cameraDistance = 14f * density
    // Κατά τη μετάβαση η σελίδα «ψήνεται» πρώτα σε μία εικόνα και μετά παίρνει διαφάνεια/περιστροφή:
    // αλλιώς κάθε κάρτα, σκιά και το ημιδιάφανο πάνελ σβήνουν ξεχωριστά και το χρώμα τρεμοπαίζει.
    compositingStrategy = if (a > 0.001f && effect != PageEffect.Slide) androidx.compose.ui.graphics.CompositingStrategy.Offscreen
        else androidx.compose.ui.graphics.CompositingStrategy.Auto
    when (effect) {
        PageEffect.Slide -> {}
        PageEffect.Fade -> { translationX = o * w; alpha = 1f - a }
        PageEffect.Zoom -> { val s = 1f - 0.22f * a; scaleX = s; scaleY = s; alpha = 1f - 0.5f * a }
        PageEffect.Depth -> if (o > 0) { translationX = o * w; val s = 1f - 0.25f * a; scaleX = s; scaleY = s; alpha = 1f - a }
        PageEffect.Stack -> if (o < 0) { translationX = o * w; val s = 0.7f + 0.3f * (1f - a); scaleX = s; scaleY = s; alpha = 1f - a }
        PageEffect.Cube -> {
            transformOrigin = TransformOrigin(if (o > 0) 1f else 0f, 0.5f)
            rotationY = -90f * o.coerceIn(-1f, 1f)
        }
        PageEffect.CubeIn -> {
            transformOrigin = TransformOrigin(if (o > 0) 1f else 0f, 0.5f)
            rotationY = 90f * o.coerceIn(-1f, 1f)
        }
        PageEffect.Flip -> { translationX = o * w; rotationY = 180f * o; alpha = if (a < 0.5f) 1f else 0f }
        PageEffect.Windmill -> {
            translationX = o * w
            transformOrigin = TransformOrigin(0.5f, 1.6f)
            rotationZ = -40f * o
            alpha = 1f - 0.4f * a
        }
        PageEffect.Carousel -> { val s = 1f - 0.18f * a; scaleX = s; scaleY = s; rotationY = 35f * o }
        PageEffect.Accordion -> {
            translationX = o * w
            transformOrigin = TransformOrigin(if (o > 0) 0f else 1f, 0.5f)
            scaleX = 1f - a
        }
        PageEffect.Tilt -> { rotationX = 18f * a; val s = 1f - 0.1f * a; scaleX = s; scaleY = s }
    }
}

@Composable
internal fun ClockHeader(prefs: Prefs) {
    val ctx = LocalContext.current
    val resumedClock = rememberResumed()
    // ενημέρωση μόνο όταν φαίνεται ο launcher (στο παρασκήνιο κοιμάται)
    val now by produceState(Date(), resumedClock) {
        value = Date()
        while (resumedClock) {
            value = Date()
            delay(60_000L - (System.currentTimeMillis() % 60_000L) + 50)
        }
    }
    val el = Locale("el", "GR")
    val time = SimpleDateFormat("HH:mm", el).format(now)
    val date = SimpleDateFormat("EEEE, d MMMM", el).format(now).replaceFirstChar { it.uppercase() }
    val open = Modifier.clickable { Actions.start(ctx, android.content.Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.45f), androidx.compose.ui.geometry.Offset(0f, 3f), 12f)
    Column(Modifier.fillMaxWidth().padding(24.dp, 18.dp, 24.dp, 8.dp).then(open)) {
        when (prefs.clockStyle) {
            ClockStyle.Big -> {
                Text(time, style = androidx.compose.ui.text.TextStyle(fontFamily = Manrope, fontSize = 84.sp, fontWeight = FontWeight.ExtraLight, letterSpacing = (-3).sp, color = Smoke.pearl, shadow = shadow))
                Text(date, style = androidx.compose.ui.text.TextStyle(fontFamily = Manrope, fontSize = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp, color = Smoke.pearl.copy(alpha = 0.82f), shadow = shadow))
            }
            ClockStyle.Minimal -> Row(verticalAlignment = Alignment.Bottom) {
                Text(time, fontSize = 34.sp, fontWeight = FontWeight.Light, color = Color.White)
                Spacer(Modifier.width(12.dp))
                Text(date, fontSize = 14.sp, color = Color.White.copy(alpha = 0.8f), modifier = Modifier.padding(bottom = 6.dp))
            }
            ClockStyle.Stacked -> {
                val (h, m) = time.split(":")
                Text(h, fontSize = 92.sp, fontWeight = FontWeight.Black, color = Color.White, lineHeight = 84.sp)
                Text(m, fontSize = 92.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary, lineHeight = 84.sp)
                Text(date, fontSize = 15.sp, color = Color.White.copy(alpha = 0.85f))
            }
            ClockStyle.Hidden -> {}
        }
    }
}

@Composable
internal fun PageIndicator(pager: PagerState, dash: Boolean) {
    // εμφανίζεται μόνο όσο αλλάζεις σελίδα· μετά σβήνει μόνο του
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(pager.isScrollInProgress) {
        if (pager.isScrollInProgress) shown = true else { kotlinx.coroutines.delay(900); shown = false }
    }
    val a by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, Motion.soft(), label = "dotsA")
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).graphicsLayer { alpha = a }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until pager.pageCount) {
            val sel = pager.currentPage == i
            val w by animateDpAsState(if (sel) 18.dp else 6.dp, label = "dot")
            if (dash && i == 0) {
                Icon(Icons.Rounded.Insights, null, tint = Color.White.copy(alpha = if (sel) 1f else 0.5f), modifier = Modifier.padding(horizontal = 3.dp).size(12.dp))
            } else {
                Box(Modifier.padding(horizontal = 3.dp).height(6.dp).width(w).clip(CircleShape).background(Color.White.copy(alpha = if (sel) 0.95f else 0.4f)))
            }
        }
    }
}

@Composable
fun SearchPill(prefs: Prefs, modifier: Modifier = Modifier, onVoice: (() -> Unit)? = null, onClick: () -> Unit) {
    // 50% του ύψους, με γράμματα και εικονίδιο αναλογικά
    val h = searchPillH(prefs)
    val tc = Color(prefs.searchTextColor)
    // στο 50% του πλάτους, στο κέντρο
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Row(
        modifier
            .fillMaxWidth(0.5f)
            .height(h)
            .smokedGlass(RoundedCornerShape(h / 2), alpha = prefs.searchOpacity / 100f, tint = Color(prefs.searchColor))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(androidx.compose.material.icons.Icons.Rounded.Search, null, tint = tc, modifier = Modifier.size((h.value * 0.45f).dp))
        Spacer(Modifier.width(8.dp))
        Text("Αναζήτηση", color = tc, fontSize = (h.value * 0.42f).sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f))
        if (onVoice != null) Icon(
            Icons.Rounded.Mic, "Φωνητική αναζήτηση", tint = tc,
            modifier = Modifier.size((h.value * 0.45f).dp).clip(CircleShape).clickable(onClick = onVoice)
        )
    }
    }
}


internal fun searchPillH(prefs: Prefs) = (prefs.searchHeight * 0.5f).coerceAtLeast(22f).dp

/**
 * Σχήμα dock με «καρτέλα» για τη μπάρα αναζήτησης: το σώμα κάτω στο πλάτος του dock και από πάνω
 * ανεβαίνει μόνο γύρω από την αναζήτηση, με μαλακές S-καμπύλες (όχι ίσια γωνία στα πλάγια).
 */
class DockTabShape(
    private val tabW: (Float) -> Float, private val tabH: Float,
    private val bodyR: Float, private val tabR: Float, private val reach: Float
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val w = size.width; val hh = size.height
        val th = tabH.coerceAtMost(hh / 2f)
        // προσοχή: coerceIn πετάει εξαίρεση αν min > max (π.χ. στο πρώτο μέτρημα με πλάτος 0)
        val twMin = 2 * tabR; val twMax = maxOf(twMin, w - 2 * bodyR - 2 * reach)
        if (w <= twMin || hh <= 0f) return androidx.compose.ui.graphics.Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, w, hh))
        val tw = tabW(w).coerceIn(twMin, twMax)
        val x0 = (w - tw) / 2f; val x1 = x0 + tw
        val R = bodyR.coerceAtMost((hh - th) / 2f)
        val rt = tabR.coerceAtMost(th)
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, th + R)
            cubicTo(0f, th + R * 0.45f, R * 0.45f, th, R, th)
            lineTo(x0 - reach, th)
            // S-καμπύλη σε όλο το ύψος της πλευράς: από το σώμα ως την αρχή της γωνίας της καρτέλας
            // ένα ενιαίο, ομαλό «καμπανάκι»: οριζόντια εφαπτομένη στο σώμα ΚΑΙ στην κορυφή (χωρίς γωνίες)
            cubicTo(x0 - reach * 0.45f, th, x0 - rt * 0.35f, 0f, x0 + rt * 0.5f, 0f)
            lineTo(x1 - rt * 0.5f, 0f)
            cubicTo(x1 + rt * 0.35f, 0f, x1 + reach * 0.45f, th, x1 + reach, th)
            lineTo(w - R, th)
            cubicTo(w - R * 0.45f, th, w, th + R * 0.45f, w, th + R)
            lineTo(w, hh - R)
            cubicTo(w, hh - R * 0.45f, w - R * 0.45f, hh, w - R, hh)
            lineTo(R, hh)
            cubicTo(R * 0.45f, hh, 0f, hh - R * 0.45f, 0f, hh - R)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(p)
    }
}

/**
 * «Λοφάκι» του dock με δύο μακρόστενα καμπύλα κουμπιά (αναζήτηση + φακός) που ακολουθούν την καμπύλη:
 * η κεντρική γραμμή τους είναι μια ήπια παραβολή (ψηλά στη μέση, χαμηλώνει προς τα έξω) και το φόντο
 * τα «αγκαλιάζει» με το ίδιο κενό g παντού, σβήνοντας ομαλά (smooth-min) στο σώμα χωρίς γωνίες.
 * Όλα σε px. b = πάχος κουμπιού, len = μήκος κάθε κουμπιού, drop = πόσο χαμηλώνουν οι άκρες.
 */
class DockHump(val b: Float, val g: Float, val len: Float, val drop: Float, val reach: Float) {
    val pillsW = 2 * len + g
    val h = b + drop               // ύψος της ζώνης των κουμπιών
    val th = g + h                 // πού ξεκινάει το σώμα (από την κορυφή του dock)
    private val m = pillsW / 2f
    private val span = m - b / 2f
    /** κεντρική γραμμή, σε συντεταγμένες της ζώνης των κουμπιών */
    fun cy(x: Float): Float { val u = (x - m) / span; return b / 2f + drop * u * u }
    private fun slope(x: Float): Float = 2f * drop * (x - m) / (span * span)
    val pillW = m - g / 2f

    /** x της κεντρικής γραμμής (τοπικά στο κουμπί) από άκρη σε άκρη· left = αριστερό κουμπί */
    private fun toBox(left: Boolean, xl: Float) = if (left) xl else xl + m + g / 2f
    private fun lineX(i: Int, n: Int) = b / 2f + (pillW - b) * i / (n - 1)

    fun pillPath(left: Boolean): android.graphics.Path {
        val src = android.graphics.Path()
        val n = 24
        for (i in 0 until n) { val xl = lineX(i, n); val y = cy(toBox(left, xl)); if (i == 0) src.moveTo(xl, y) else src.lineTo(xl, y) }
        val p = android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE; strokeWidth = b
            strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val out = android.graphics.Path()
        @Suppress("DEPRECATION") p.getFillPath(src, out)
        return out
    }

    /** 5 σημεία κεντρικής γραμμής + μισό πάχος, για τη διάθλαση του γυαλιού */
    fun capsule(left: Boolean): FloatArray {
        val a = FloatArray(11)
        for (i in 0 until 5) { val xl = lineX(i, 5); a[i * 2] = xl; a[i * 2 + 1] = cy(toBox(left, xl)) }
        a[10] = b / 2f
        return a
    }

    fun pillShape(left: Boolean): androidx.compose.ui.graphics.Shape {
        val path = pillPath(left).asComposePath()
        return androidx.compose.foundation.shape.GenericShape { _, _ -> addPath(path) }
    }

    /** πάνω άκρη του φόντου στο x (συντεταγμένες της ζώνης), πριν ενωθεί με το σώμα */
    private fun top(x: Float): Float {
        val r = b / 2f + g
        var t = Float.MAX_VALUE
        if (x >= b / 2f && x <= pillsW - b / 2f) {
            val s = slope(x)
            t = g + cy(x) - r * kotlin.math.sqrt(1f + s * s)
        }
        for (ex in floatArrayOf(b / 2f, pillsW - b / 2f)) {
            val dx = x - ex
            if (kotlin.math.abs(dx) < r) t = minOf(t, g + cy(ex) - kotlin.math.sqrt(r * r - dx * dx))
        }
        return t
    }

    private fun smin(a: Float, c: Float, k: Float): Float {
        val hh = (k - kotlin.math.abs(a - c)).coerceAtLeast(0f) / k
        return minOf(a, c) - hh * hh * k / 4f
    }

    fun shape(bodyR: Float): androidx.compose.ui.graphics.Shape = object : androidx.compose.ui.graphics.Shape {
        override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
            val w = size.width; val hh = size.height
            if (w <= 0f || hh <= th) return androidx.compose.ui.graphics.Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, w, hh))
            val R = bodyR.coerceAtMost((hh - th) / 2f).coerceAtMost(w / 2f)
            val ox = (w - pillsW) / 2f
            // κάθε σημείο της κάψουλας «ρίχνει» μια απαλή φούστα (smoothstep σε πλάτος reach) → φαρδιά, ομαλή
            // καμπύλη ως το σώμα, χωρίς το κάθετο σκαλοπάτι που άφηνε η άκρη της κάψουλας
            val step = 1.5f
            val n = ((w - 2 * R) / step).toInt().coerceAtLeast(1)
            val raw = FloatArray(n) { top(R + it * step - ox) }
            val win = (reach / step).toInt()
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, th + R)
                cubicTo(0f, th + R * 0.448f, R * 0.448f, th, R, th)
                for (i in 0 until n) {
                    var best = th
                    for (j in maxOf(0, i - win)..minOf(n - 1, i + win)) {
                        val t = raw[j]
                        if (t == Float.MAX_VALUE) continue
                        val u = (kotlin.math.abs(i - j) * step / reach).coerceIn(0f, 1f)
                        best = minOf(best, t + th * u * u * (3f - 2f * u))
                    }
                    // ομαλή ένωση με το σώμα που ΔΕΝ ανεβάζει τη βάση (το smin άφηνε σκαλοπάτι στις γωνίες)
                    val dd = th - best; val kk = g * 2f
                    lineTo(R + i * step, th - if (dd < kk) dd * dd / (2f * kk) else dd - kk / 2f)
                }
                lineTo(w - R, th)
                cubicTo(w - R * 0.448f, th, w, th + R * 0.448f, w, th + R)
                lineTo(w, hh - R)
                cubicTo(w, hh - R * 0.448f, w - R * 0.448f, hh, w - R, hh)
                lineTo(R, hh)
                cubicTo(R * 0.448f, hh, 0f, hh - R * 0.448f, 0f, hh - R)
                close()
            }
            return androidx.compose.ui.graphics.Outline.Generic(p)
        }
    }
}
