package com.crator.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Liquid Glass σε όλο το περιβάλλον.
 *
 * Ο launcher δεν «βλέπει» πίσω του (η ταπετσαρία τη ζωγραφίζει το σύστημα), οπότε κρατάμε ένα μικρό
 * αντίγραφο της ταπετσαρίας (1/6 της οθόνης): θολωμένο ΚΑΙ με κορεσμό 180% (αλλιώς το θόλωμα ξεπλένει
 * τα χρώματα σε γκρι). Κάθε γυάλινη επιφάνεια ζωγραφίζει το κομμάτι που βρίσκεται από κάτω της,
 * με διάθλαση στις άκρες (AGSL, Android 13+), λεπτή φωτεινή ακμή 1px και σκούρα/frosted απόχρωση.
 */
object Glass {
    var enabled by mutableStateOf(false)
    /** 0..1 θόλωμα (frosted) */
    var frost by mutableFloatStateOf(0.55f)
    /** 0..1 πόσο σκούρο */
    var dark by mutableFloatStateOf(0.5f)
    /** Τόνος: false = σκούρο γυαλί, true = λευκό γυαλί */
    var light by mutableStateOf(false)
    /** 0..1 διάθλαση στις άκρες */
    var refraction by mutableFloatStateOf(0.6f)
    /** ταπετσαρία + τα εικονίδια της αρχικής (θολά) */
    var backdropIcons by mutableStateOf<ImageBitmap?>(null)
        private set
    /** false όσο κυλάει η σελίδα ή όταν είσαι στο ταμπλό: τότε κανένα γυαλί δεν δείχνει εικονίδια */
    var iconsLive by mutableStateOf(true)
    var backdrop by mutableStateOf<ImageBitmap?>(null)
        private set
    /** true αν διαβάσαμε την πραγματική ταπετσαρία (αλλιώς χρώματα της ταπετσαρίας) */
    var realWallpaper by mutableStateOf(false)
        private set
    /** px backdrop ανά px οθόνης */
    var scale = 1f / 6f
        private set
    var version by mutableIntStateOf(0)
        private set
    /** αυξάνεται σε κάθε καρέ κίνησης σελίδας → οι γυάλινες επιφάνειες ξαναδιαβάζουν τη θέση τους */
    var motion by mutableIntStateOf(0)
    /** Εμφάνιση: "classic" (το γυαλί του Crator) ή μία από τις 4 του Charles: prism, dome, crystal, frost */
    var look by mutableStateOf("classic")
    val charles: CharlesLook? get() = CHARLES_LOOKS[look]
    /** καθαρό (χωρίς θόλωμα) φόντο: το χρειάζεται το χείλος του dome */
    var sharp by mutableStateOf<ImageBitmap?>(null)
        private set
    var sharpIcons by mutableStateOf<ImageBitmap?>(null)
        private set
    /** σταθερό frost (≈7.5dp), ανεξάρτητο από το ρυθμιστικό: η μέση του ανοιχτού φακέλου */
    var frosted by mutableStateOf<ImageBitmap?>(null)
        private set
    private var density = 3f

    private var source: Bitmap? = null // ταπετσαρία σε μικρό μέγεθος, με κορεσμό, χωρίς θόλωμα
    private var job: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main)

    /** id ταπετσαρίας + μέγεθος οθόνης της τελευταίας ανάγνωσης: αν δεν άλλαξαν, δεν ξαναδιαβάζουμε */
    private var loadedKey: String? = null

    private fun wallpaperKey(ctx: Context): String? = runCatching {
        val wm = WallpaperManager.getInstance(ctx)
        val b = ctx.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        "${wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM)}|${b.width()}x${b.height()}|${charles != null}"
    }.getOrNull()

    /**
     * Ξαναδιαβάζει την ταπετσαρία — μόνο αν άλλαξε (ή άλλαξε η οθόνη / δεν είχαμε πρόσβαση).
     * Η πλήρης ανάγνωση είναι βαριά (~15–30MB), οπότε ΔΕΝ γίνεται σε κάθε επιστροφή στην αρχική.
     */
    fun reload(ctx: Context, force: Boolean = false) {
        if (!enabled) return
        val app = ctx.applicationContext
        val key = wallpaperKey(app)
        if (!force && key != null && key == loadedKey && source != null && realWallpaper) {
            if (backdrop == null) rebuild()
            return
        }
        job?.cancel()
        job = scope.launch {
            val src = withContext(Dispatchers.Default) { runCatching { loadSource(app) }.getOrNull() }
            source = src
            loadedKey = if (src != null) key else null
            rebuildNow()
        }
    }

    /** Αλλαγή θολώματος: ξαναθολώνει το μικρό αντίγραφο (φτηνό) */
    fun rebuild() {
        job?.cancel()
        job = scope.launch { delay(60); rebuildNow() }
    }

    // ---- ό,τι βρίσκεται πίσω από το γυαλί: εκτός από την ταπετσαρία, και τα εικονίδια της αρχικής ----
    private val icons = HashMap<Any, Pair<androidx.compose.ui.geometry.Rect, ImageBitmap>>()
    private var iconJob: Job? = null

    /** Εικονίδιο της αρχικής στη θέση του στην οθόνη: μπαίνει στο «φόντο» του γυαλιού (θολό, με διάθλαση) */
    fun putIcon(key: Any, rect: androidx.compose.ui.geometry.Rect, bmp: ImageBitmap) {
        val old = icons[key]
        if (old != null && old.second === bmp && kotlin.math.abs(old.first.left - rect.left) < 2f && kotlin.math.abs(old.first.top - rect.top) < 2f
            && kotlin.math.abs(old.first.width - rect.width) < 2f) return
        icons[key] = rect to bmp
        scheduleIcons()
    }
    fun removeIcon(key: Any) { if (icons.remove(key) != null) scheduleIcons() }
    /** αλλαγές όσο κυλάει η σελίδα: μόνο σημειώνονται, το φόντο ξαναφτιάχνεται μία φορά όταν ηρεμήσει */
    private var iconsDirty = false
    /** Καλείται όταν σταματήσει η κίνηση της σελίδας: αν άλλαξαν θέσεις, ένα rebuild */
    fun flushIcons() {
        if (!iconsDirty || !enabled) return
        iconsDirty = false
        iconJob?.cancel()
        iconJob = scope.launch { rebuildNow() }
    }
    private fun scheduleIcons() {
        if (!enabled) return
        // κατά το scroll: καμία coroutine ανά καρέ ανά εικονίδιο — μόνο σημαία
        if (!iconsLive) { iconsDirty = true; return }
        iconJob?.cancel()
        // περιμένουμε να ηρεμήσει (κύλιση σελίδας, σύρσιμο) και ξαναφτιάχνουμε μία φορά
        iconJob = scope.launch { delay(220); rebuildNow() }
    }

    private fun composite(src: Bitmap, list: List<Pair<androidx.compose.ui.geometry.Rect, ImageBitmap>>): Bitmap {
        if (list.isEmpty()) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val k = scale
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val clip = android.graphics.Path()
        list.forEach { (r, b) ->
            val dst = android.graphics.RectF(r.left * k, r.top * k, r.right * k, r.bottom * k)
            if (dst.right < 0 || dst.bottom < 0 || dst.left > out.width || dst.top > out.height) return@forEach
            clip.reset(); clip.addOval(dst, android.graphics.Path.Direction.CW)
            c.save(); c.clipPath(clip)
            runCatching { c.drawBitmap(b.asAndroidBitmap(), null, dst, p) }
            c.restore()
        }
        return out
    }

    private suspend fun rebuildNow() {
        val src = source ?: return
        val look = charles
        // Charles: θόλωμα 0..30dp (σ) πάνω στην οθόνη· κλασικό: όπως πριν
        val r = if (look != null) (frost * 30f * density * scale).roundToInt() else (frost * 14f).roundToInt()
        val list = icons.values.toList()
        // δύο φόντα: μόνο ταπετσαρία (ταμπλό, άλλες σελίδες) και ταπετσαρία + εικονίδια (dock, ίδια σελίδα)
        val (plain, withIcons) = withContext(Dispatchers.Default) {
            val p = blur(src, r)
            p to (if (list.isEmpty()) p else blur(composite(src, list), r))
        }
        // καθαρό φόντο: το χείλος του dome και του ανοιχτού φακέλου (frost + prism)
        sharp = src.asImageBitmap()
        if (look != null && look.rimSharp1 > 0f) {
            val s = withContext(Dispatchers.Default) { if (list.isEmpty()) src else composite(src, list) }
            sharpIcons = if (s === src) sharp else s.asImageBitmap()
        } else sharpIcons = null
        val rf = (0.25f * 30f * density * scale).roundToInt()
        frosted = (if (rf == r) plain else withContext(Dispatchers.Default) { blur(src, rf) }).asImageBitmap()
        backdrop = plain.asImageBitmap()
        backdropIcons = if (withIcons === plain) backdrop else withIcons.asImageBitmap()
        version++
    }

    fun release() { source = null; backdrop = null; backdropIcons = null; sharp = null; sharpIcons = null; frosted = null; loadedKey = null }

    private fun loadSource(ctx: Context): Bitmap {
        val wm = WallpaperManager.getInstance(ctx)
        val metrics = ctx.resources.displayMetrics
        val bounds = runCatching {
            ctx.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        }.getOrNull()
        val sw = bounds?.width() ?: metrics.widthPixels
        val sh = bounds?.height() ?: metrics.heightPixels
        density = metrics.density
        // οι εμφανίσεις του Charles δείχνουν το φόντο καθαρό (crystal, prism) → διπλή ανάλυση
        val div = if (charles != null) 3 else 6
        val w = max(8, sw / div); val h = max(8, sh / div)
        scale = w.toFloat() / sw
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        // κορεσμός 180%: το χρώμα μένει ζωντανό μετά το θόλωμα (οι εμφανίσεις του Charles: αληθινά χρώματα)
        val sat = if (charles != null) 1f else 1.8f
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(sat) })
        }
        val d: Drawable? = runCatching { wm.drawable }.getOrNull()
        realWallpaper = d != null
        if (d != null) {
            val iw = d.intrinsicWidth.takeIf { it > 0 } ?: w
            val ih = d.intrinsicHeight.takeIf { it > 0 } ?: h
            // center-crop όπως το σύστημα
            val k = max(w.toFloat() / iw, h.toFloat() / ih)
            val dw = iw * k; val dh = ih * k
            val tmp = Bitmap.createBitmap(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, tmp.width, tmp.height)
            d.draw(Canvas(tmp))
            c.drawBitmap(tmp, (w - dw) / 2f, (h - dh) / 2f, paint)
            tmp.recycle()
        } else {
            // χωρίς πρόσβαση: διαβάθμιση από τα χρώματα της ταπετσαρίας
            val wc = runCatching { wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
            val p = wc?.primaryColor?.toArgb() ?: 0xFF202028.toInt()
            val s = wc?.secondaryColor?.toArgb() ?: p
            val t = wc?.tertiaryColor?.toArgb() ?: s
            val g = Paint().apply {
                shader = android.graphics.LinearGradient(0f, 0f, w * 0.4f, h.toFloat(), intArrayOf(p, s, t), null, Shader.TileMode.CLAMP)
                colorFilter = paint.colorFilter
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), g)
        }
        return out
    }

    /** Γρήγορο θόλωμα: 3 περάσματα box blur (≈ gaussian) σε μικρή εικόνα */
    private fun blur(src: Bitmap, r: Int): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        if (r > 0) {
            val tmp = IntArray(w * h)
            repeat(3) {
                boxH(px, tmp, w, h, r); boxV(tmp, px, w, h, r)
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun boxH(s: IntArray, d: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            var ra = 0; var ga = 0; var ba = 0
            val row = y * w
            for (i in -r..r) { val p = s[row + i.coerceIn(0, w - 1)]; ra += (p shr 16) and 255; ga += (p shr 8) and 255; ba += p and 255 }
            for (x in 0 until w) {
                d[row + x] = (0xFF shl 24) or ((ra / div) shl 16) or ((ga / div) shl 8) or (ba / div)
                val a = s[row + (x - r).coerceIn(0, w - 1)]; val b = s[row + (x + r + 1).coerceIn(0, w - 1)]
                ra += ((b shr 16) and 255) - ((a shr 16) and 255)
                ga += ((b shr 8) and 255) - ((a shr 8) and 255)
                ba += (b and 255) - (a and 255)
            }
        }
    }

    private fun boxV(s: IntArray, d: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var ra = 0; var ga = 0; var ba = 0
            for (i in -r..r) { val p = s[i.coerceIn(0, h - 1) * w + x]; ra += (p shr 16) and 255; ga += (p shr 8) and 255; ba += p and 255 }
            for (y in 0 until h) {
                d[y * w + x] = (0xFF shl 24) or ((ra / div) shl 16) or ((ga / div) shl 8) or (ba / div)
                val a = s[(y - r).coerceIn(0, h - 1) * w + x]; val b = s[(y + r + 1).coerceIn(0, h - 1) * w + x]
                ra += ((b shr 16) and 255) - ((a shr 16) and 255)
                ga += ((b shr 8) and 255) - ((a shr 8) and 255)
                ba += (b and 255) - (a and 255)
            }
        }
    }

    // ---------- AGSL: διάθλαση στις άκρες + κατοπτρική λάμψη ----------
    const val SHADER = """
uniform shader img;
uniform float2 size;
uniform float3 hx;
uniform float3 hy;
uniform float3 hz;
uniform float k;
uniform float radius;
uniform float bezel;
uniform float strength;
uniform half4 tint;
uniform float rim;
uniform float mode;      // 0 = στρογγυλεμένο ορθογώνιο, 1 = καμπύλη κάψουλα (πολυγραμμή 5 σημείων)
uniform float2 q0;
uniform float2 q1;
uniform float2 q2;
uniform float2 q3;
uniform float2 q4;
uniform float hw;
float sdRR(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
float seg(float2 p, float2 a, float2 b) {
    float2 pa = p - a; float2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-4), 0.0, 1.0);
    return length(pa - ba * h);
}
float sdf(float2 xy) {
    if (mode > 0.5) {
        float d = min(min(seg(xy, q0, q1), seg(xy, q1, q2)), min(seg(xy, q2, q3), seg(xy, q3, q4)));
        return d - hw;
    }
    float2 c = size * 0.5;
    return sdRR(xy - c, c, radius);
}
// τοπικό σημείο → πραγματική θέση στην οθόνη (ομογραφία: περιλαμβάνει περιστροφή/ζουμ/προοπτική της σελίδας)
float2 toScreen(float2 p) {
    float3 q = float3(p / size, 1.0);
    return float2(dot(hx, q), dot(hy, q)) / dot(hz, q);
}
half4 main(float2 xy) {
    float d = -sdf(xy);
    float t = clamp(d / bezel, 0.0, 1.0);
    float e = 1.0;
    float2 g = float2(sdf(xy + float2(e, 0.0)) - sdf(xy - float2(e, 0.0)),
                      sdf(xy + float2(0.0, e)) - sdf(xy - float2(0.0, e)));
    float2 n = normalize(g + float2(1e-5, 1e-5));
    float u = 1.0 - t;
    // κυρτό «squircle» προφίλ h(t) = (1-(1-t)^4)^(1/4): η κλίση h'(t) λυγίζει δυνατά στο χείλος, επίπεδο κέντρο
    float tc = max(t, 0.02);
    float uc = 1.0 - tc;
    float bend = (t < 1.0) ? (uc * uc * uc * pow(1.0 - uc * uc * uc * uc, -0.75)) / 6.4 : 0.0;
    float2 off = -n * bend * strength * bezel;
    // χρωματική ανάλυση: R/G/B λυγίζουν λίγο διαφορετικά → χρωματιστή παρυφή στο χείλος
    half r = img.eval(toScreen(xy + off * 0.93) * k).r;
    half4 col = img.eval(toScreen(xy + off) * k);
    half b = img.eval(toScreen(xy + off * 1.07) * k).b;
    half3 rgb = half3(r, col.g, b);
    half l = dot(rgb, half3(0.2126, 0.7152, 0.0722));
    rgb = clamp(mix(half3(l), rgb, 1.15), 0.0, 1.0);
    // κατοπτρική λάμψη: φως από πάνω-αριστερά, αχνή αντανάκλαση κάτω-δεξιά, μόνο στο χείλος
    float dl = dot(n, normalize(float2(-0.6, -0.8)));
    float spec = (pow(max(dl, 0.0), 2.0) + 0.3 * pow(max(-dl, 0.0), 2.0)) * u * u;
    rgb = mix(rgb, tint.rgb, tint.a) + half3(spec * rim);
    return half4(rgb, 1.0);
}
"""
}

/**
 * Οι 4 εμφανίσεις του charles-liquid-glass (Charles Liu, MIT — github.com/LemonFace0309/charles-skills).
 * Τιμές μετρημένες καρέ-καρέ. Μήκη σε «μονάδες»: το πλακίδιο είναι 608.56 μονάδες, οπότε η εμφάνιση κρατάει σε κάθε μέγεθος.
 * Εδώ μία μονάδα = κοντή πλευρά της επιφάνειας / 608.56 (με ταβάνι, ώστε το συρτάρι να μη λυγίζει σαν φακός).
 */
class CharlesLook(
    val label: String,
    /** τι κάνει, μία γραμμή για τις ρυθμίσεις */
    val about: String,
    val aimCentre: Boolean, val bevel: Float, val refract: Float, val curve: Float,
    val disperse: FloatArray, val tint: Float, val tintTone: Float,
    /** angle (μοίρες, 0 = δεξιά, 90 = κάτω), gain, reach, curve, lift */
    val light: FloatArray,
    /** width, soft, alpha, sideNarrow, sideDim, faceWide, faceAngle */
    val rim: FloatArray,
    /** [dx, dy, sigma, alpha] ×2 (εσωτερικές φωτεινές «χείλες») */
    val lips: FloatArray,
    val rimSharp0: Float = 0f, val rimSharp1: Float = 0f,
    /** προεπιλογή του ρυθμιστικού «Θόλωμα» (0..100 → 0..30dp) */
    val frostDefault: Int,
)

private val LIGHT_STD = floatArrayOf(31f, 0.0533f, 110.2f, 2.09f, 0.0007f)
private val RIM_STD = floatArrayOf(4.85f, 0.79f, 1f, 0.096f, 0.023f, 0f, 0f)
private val LIP_STD = floatArrayOf(0f, -11.88f, 7.77f, 0.551f, 0f, 5.36f, 4.62f, 0.903f)

val CHARLES_LOOKS: Map<String, CharlesLook> = linkedMapOf(
    "prism" to CharlesLook(
        "Prism", "Το κέντρο καθαρό, οι άκρες λυγίζουν προς τα μέσα σε ουράνιο τόξο. Για εντυπωσιακό γυαλί.",
        aimCentre = true, bevel = 195.7f, refract = 197.6f, curve = 3.593f,
        disperse = floatArrayOf(1.094f, 1f, 0.9055f), tint = 0.0054f, tintTone = 0f,
        light = floatArrayOf(-60.2f, 0.0148f, 188.7f, 1.22f, 0.0015f),
        rim = floatArrayOf(1.89f, 0.83f, 0.885f, 0f, 0f, 0.9f, -90f),
        lips = FloatArray(8), frostDefault = 2,
    ),
    "dome" to CharlesLook(
        "Dome", "Βαρύ θόλωμα στη μέση, καθαρό λυγισμένο χείλος. Χοντρό, μαλακό γυαλί.",
        aimCentre = false, bevel = 116.5f, refract = 121.1f, curve = 3.53f,
        disperse = floatArrayOf(1f, 1f, 1f), tint = 0.059f, tintTone = 1f,
        light = LIGHT_STD, rim = RIM_STD, lips = LIP_STD, rimSharp0 = 0.35f, rimSharp1 = 0.65f, frostDefault = 35,
    ),
    "crystal" to CharlesLook(
        "Crystal", "Το 62% στη μέση ακριβώς καθαρό, λυγίζει μόνο το χείλος. Ό,τι είναι από κάτω διαβάζεται.",
        aimCentre = false, bevel = 116.5f, refract = 121.1f, curve = 3.53f,
        disperse = floatArrayOf(1.0078f, 1f, 0.992f), tint = 0.059f, tintTone = 1f,
        light = LIGHT_STD, rim = RIM_STD, lips = LIP_STD, frostDefault = 0,
    ),
    "frost" to CharlesLook(
        "Frost", "Ομοιόμορφο θόλωμα χωρίς λύγισμα. Το πιο ευανάγνωστο για κείμενο και κουμπιά πάνω στο γυαλί.",
        aimCentre = false, bevel = 116.5f, refract = 0f, curve = 3.53f,
        disperse = floatArrayOf(1f, 1f, 1f), tint = 0.059f, tintTone = 1f,
        light = floatArrayOf(31f, 0.05f, 165f, 1.9f, 0.002f), rim = RIM_STD, lips = LIP_STD, frostDefault = 15,
    ),
)

/**
 * Ανοιχτός φάκελος: frost στη μέση, prism στις άκρες. Η γεωμετρία και το ουράνιο τόξο του prism, πάνω σε σταθερό
 * frost· το χείλος δείχνει το φόντο καθαρό (όπως στο dome), ώστε το ουράνιο τόξο να μη θολώνει.
 */
val FOLDER_LOOK = CharlesLook(
    "Frost + Prism", "Θόλωμα στη μέση, λύγισμα με ουράνιο τόξο στις άκρες.",
    aimCentre = true, bevel = 195.7f, refract = 197.6f, curve = 3.593f,
    disperse = floatArrayOf(1.094f, 1f, 0.9055f), tint = 0.059f, tintTone = 1f,
    light = floatArrayOf(-60.2f, 0.0148f, 188.7f, 1.22f, 0.0015f),
    rim = floatArrayOf(1.89f, 0.83f, 0f, 0f, 0f, 0.9f, -90f),
    lips = FloatArray(8), rimSharp0 = 0.35f, rimSharp1 = 0.65f, frostDefault = 25,
)

const val CHARLES_SHADER = """
uniform shader img;
uniform shader sharp;
uniform float2 size;
uniform float3 hx;
uniform float3 hy;
uniform float3 hz;
uniform float k;
uniform float radius;
uniform float mode;
uniform float2 q0;
uniform float2 q1;
uniform float2 q2;
uniform float2 q3;
uniform float2 q4;
uniform float hw;
uniform float unit;
uniform float bevel;
uniform float refr;
uniform float curve;
uniform float aimC;
uniform float3 disp;
uniform float2 rimSharp;
uniform float lookTint;
uniform float tintTone;
uniform float4 light;
uniform float2 lightDir;
uniform float2 rimW;
uniform float rimSoft;
uniform float2 rimSide;
uniform float4 rim2;
uniform float4 lipA;
uniform float4 lipB;
uniform half4 tint;
float sdRR(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
float seg(float2 p, float2 a, float2 b) {
    float2 pa = p - a; float2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-4), 0.0, 1.0);
    return length(pa - ba * h);
}
float sdf(float2 xy) {
    if (mode > 0.5) {
        float d = min(min(seg(xy, q0, q1), seg(xy, q1, q2)), min(seg(xy, q2, q3), seg(xy, q3, q4)));
        return d - hw;
    }
    float2 c = size * 0.5;
    return sdRR(xy - c, c, radius);
}
float2 toScreen(float2 p) {
    float3 q = float3(p / size, 1.0);
    return float2(dot(hx, q), dot(hy, q)) / dot(hz, q);
}
half3 softAt(float2 p) { return img.eval(toScreen(p) * k).rgb; }
half3 sharpAt(float2 p) { return sharp.eval(toScreen(p) * k).rgb; }
float lip(float2 xy, float4 L) {
    if (L.w <= 0.0) return 0.0;
    float s2 = sdf(xy - L.xy * unit);
    float w = max(L.z * unit * 1.5, 0.5);
    float m = 1.0 - smoothstep(-w, w, s2);   // η σιλουέτα μετατοπισμένη και θολή
    return L.w * (1.0 - m);
}
half4 main(float2 xy) {
    float sd = sdf(xy);
    float2 g = float2(sdf(xy + float2(1.0, 0.0)) - sdf(xy - float2(1.0, 0.0)),
                      sdf(xy + float2(0.0, 1.0)) - sdf(xy - float2(0.0, 1.0)));
    float2 n = normalize(g + float2(1e-5, 1e-5));
    float e = max(-sd, 0.0) / unit;
    // διάθλαση: κοιτάζει πιο μέσα, όσο πιο κοντά στο χείλος, κατά refr * (1 - e/bevel)^curve
    float t = clamp(1.0 - e / bevel, 0.0, 1.0);
    float kk = refr * pow(t, curve) * unit;
    float2 aim = n;
    if (aimC > 0.5 && mode < 0.5) {
        float m = min(size.x, size.y) * 0.5;
        float2 v = xy - clamp(xy, float2(m), size - float2(m));
        float lv = length(v);
        if (lv > 1e-3) aim = v / lv;
    }
    float2 o = aim * kk;
    half3 col = half3(softAt(xy - o * disp.r).r, softAt(xy - o * disp.g).g, softAt(xy - o * disp.b).b);
    if (rimSharp.y > 0.0) {
        half3 s = half3(sharpAt(xy - o * disp.r).r, sharpAt(xy - o * disp.g).g, sharpAt(xy - o * disp.b).b);
        col = mix(col, s, half(smoothstep(rimSharp.x, rimSharp.y, t)));
    }
    // το φως της λοξότμησης, πριν την απόχρωση
    float bev = pow(clamp(1.0 - e / light.y, 0.0, 1.0), light.z);
    col = clamp(col + half3(light.x * bev * dot(n, lightDir) + light.w * bev), 0.0, 1.0);
    col = mix(col, half3(tintTone), half(lookTint));
    // του Crator: σκουρότητα / χρώμα του στοιχείου, για να διαβάζονται τα γράμματα
    col = mix(col, tint.rgb, tint.a);
    col = mix(col, half3(1.0), half(clamp(lip(xy, lipA) + lip(xy, lipB), 0.0, 1.0)));
    // το χείλος: λευκή γραμμή, πιο στενή και πιο γκρι στα πλάγια
    float nx4 = n.x * n.x; nx4 *= nx4;
    float facing = dot(n, rim2.zw);
    float rw = rimW.x * (1.0 - rimSide.x * nx4) * (1.0 + rim2.x * max(facing, 0.0));
    float core = clamp((rw - e) / (2.0 * rimSoft) + 0.5, 0.0, 1.0) * rimW.y;
    col = mix(col, half3(1.0 - rimSide.y * nx4), half(core));
    return half4(col, 1.0);
}
"""

/**
 * Πλαίσιο σελίδας: μέσα σε μια σελίδα που περιστρέφεται/ζουμάρει (εφέ αλλαγής σελίδας) η θέση στο παράθυρο
 * «τρελαίνεται» και το γυαλί έδειχνε μαύρες λάμψεις. Μετράμε λοιπόν τη θέση ΜΕΣΑ στη σελίδα (χωρίς το εφέ)
 * και προσθέτουμε μόνο την οριζόντια μετατόπιση της σελίδας.
 */
class GlassFrame(val coords: () -> LayoutCoordinates?, val offset: () -> Offset)
val LocalGlassFrame = androidx.compose.runtime.staticCompositionLocalOf<GlassFrame?> { null }

/** Γυάλινη επιφάνεια με την ταπετσαρία από πίσω (θολή, κορεσμένη, με διάθλαση στις άκρες) */
/**
 * @param capsule καμπύλη κάψουλα αντί για στρογγυλεμένο ορθογώνιο: 5 σημεία της κεντρικής γραμμής (x,y ×5, τοπικά px)
 *  και στο τέλος το μισό πάχος → 11 τιμές. Η διάθλαση ακολουθεί τότε την καμπύλη, όχι το κουτί.
 */
fun Modifier.liquidGlass(shape: Shape, tint: Color = Color.Black, tintAlpha: Float = -1f, edge: Boolean = true, capsule: FloatArray? = null,
                         /** δική της εμφάνιση (π.χ. ανοιχτός φάκελος), ανεξάρτητα από τη ρύθμιση */
                         override: CharlesLook? = null): Modifier = composed {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val posState = remember { mutableStateOf(Offset.Zero) }
    val frame = LocalGlassFrame.current
    val seesIcons = LocalGlassSeesIcons.current
    val shader = remember { if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(Glass.SHADER) }.getOrNull() else null }
    val cshader = remember { if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(CHARLES_SHADER) }.getOrNull() else null }
    val sharpHolder = remember { arrayOfNulls<Any>(2) } // [ImageBitmap, BitmapShader] για το καθαρό φόντο
    val holder = remember { arrayOfNulls<Any>(2) } // [ImageBitmap, BitmapShader]
    this
        .onPlaced { coords[0] = it }
        .onGloballyPositioned { posState.value = it.positionInWindow() }
        .drawBehind {
            // μόνο το dock και τα γυάλινα της ίδιας σελίδας «βλέπουν» τα εικονίδια, και μόνο όταν η σελίδα είναι ακίνητη
            val bmp = if (override != null) (Glass.frosted ?: Glass.backdrop)
                else if (seesIcons && Glass.iconsLive) (Glass.backdropIcons ?: Glass.backdrop) else Glass.backdrop
            Glass.version // ξαναζωγραφίζει όταν αλλάζει το θόλωμα
            Glass.motion // ...και σε κάθε καρέ που κινείται η σελίδα
            posState.value
            val outline = shape.createOutline(size, layoutDirection, this)
            // απόχρωση: σκούρο (ή το χρώμα του στοιχείου, απαλά)
            val neutral = tint.luminance() < 0.06f
            val light = Glass.light
            val base = if (neutral) (if (light) Color.White else Color.Black) else tint
            // λευκό: πιο χαμηλό ταβάνι ώστε τα λευκά γράμματα να διαβάζονται
            val a = if (tintAlpha >= 0f) tintAlpha
                else if (neutral) (if (light) 0.08f + Glass.dark * 0.32f else 0.12f + Glass.dark * 0.6f)
                else 0.18f + Glass.dark * 0.3f
            val mine = coords[0]?.takeIf { it.isAttached }
            val fc = frame?.coords?.invoke()?.takeIf { it.isAttached }
            val pos = when {
                mine == null -> Offset.Zero
                else -> mine.positionInWindow()
            }
            if (bmp != null) {
                val radius = when (outline) {
                    is Outline.Rounded -> outline.roundRect.let { maxOf(it.topLeftCornerRadius.x, it.topRightCornerRadius.x, it.bottomLeftCornerRadius.x, it.bottomRightCornerRadius.x) }
                    is Outline.Rectangle -> 0f
                    // γενικό σχήμα (π.χ. squircle φακέλου): ΟΧΙ κύκλος — αλλιώς φαινόταν κυκλική «σκιά» στις γωνίες
                    else -> minOf(size.width, size.height) * 0.3f
                }.coerceAtMost(minOf(size.width, size.height) / 2f)
                val look = override ?: Glass.charles
                if (look != null && cshader != null) {
                    // ---- οι εμφανίσεις του Charles: prism / dome / crystal / frost ----
                    val sh = cshader
                    if (holder[0] !== bmp) {
                        holder[0] = bmp
                        holder[1] = BitmapShader(bmp.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    }
                    sh.setInputShader("img", holder[1] as BitmapShader)
                    val sb = (if (override == null && seesIcons && Glass.iconsLive) (Glass.sharpIcons ?: Glass.sharp) else Glass.sharp) ?: bmp
                    if (sharpHolder[0] !== sb) {
                        sharpHolder[0] = sb
                        sharpHolder[1] = BitmapShader(sb.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    }
                    sh.setInputShader("sharp", sharpHolder[1] as BitmapShader)
                    sh.setFloatUniform("size", size.width, size.height)
                    val h = mine?.let { c ->
                        runCatching {
                            val p0 = c.localToWindow(Offset.Zero); val p1 = c.localToWindow(Offset(size.width, 0f))
                            val p2 = c.localToWindow(Offset(size.width, size.height)); val p3 = c.localToWindow(Offset(0f, size.height))
                            squareToQuad(p0, p1, p2, p3)
                        }.getOrNull()
                    } ?: floatArrayOf(size.width, 0f, pos.x, 0f, size.height, pos.y, 0f, 0f, 1f)
                    sh.setFloatUniform("hx", h[0], h[1], h[2])
                    sh.setFloatUniform("hy", h[3], h[4], h[5])
                    sh.setFloatUniform("hz", h[6], h[7], h[8])
                    sh.setFloatUniform("k", Glass.scale)
                    sh.setFloatUniform("radius", radius)
                    val cap = capsule?.takeIf { it.size >= 11 }
                    sh.setFloatUniform("mode", if (cap != null) 1f else 0f)
                    val q = cap ?: FloatArray(11)
                    for (i in 0 until 5) sh.setFloatUniform("q$i", q[i * 2], q[i * 2 + 1])
                    sh.setFloatUniform("hw", q[10])
                    // μία μονάδα = κοντή πλευρά / 608.56· ταβάνι 150dp ώστε τα μεγάλα πάνελ να μη γίνονται φακός
                    val thick = if (cap != null) cap[10] * 2f else minOf(size.width, size.height)
                    val unit = minOf(thick, 150.dp.toPx()) / 608.56f
                    sh.setFloatUniform("unit", unit)
                    sh.setFloatUniform("bevel", look.bevel)
                    // ρυθμιστικό διάθλασης: 50% = η μετρημένη τιμή, 0..200%
                    sh.setFloatUniform("refr", look.refract * (if (override != null) 1f else Glass.refraction * 2f))
                    sh.setFloatUniform("curve", look.curve)
                    sh.setFloatUniform("aimC", if (look.aimCentre) 1f else 0f)
                    sh.setFloatUniform("disp", look.disperse[0], look.disperse[1], look.disperse[2])
                    sh.setFloatUniform("rimSharp", look.rimSharp0, look.rimSharp1)
                    sh.setFloatUniform("lookTint", look.tint)
                    sh.setFloatUniform("tintTone", look.tintTone)
                    val la = Math.toRadians(look.light[0].toDouble())
                    sh.setFloatUniform("light", look.light[1], look.light[2], look.light[3], look.light[4])
                    sh.setFloatUniform("lightDir", kotlin.math.cos(la).toFloat(), kotlin.math.sin(la).toFloat())
                    // περίγραμμα: όχι το λευκό χείλος του Charles — η αχνή ακμή 1px του Crator (πιο κάτω), όπως στο κλασικό
                    sh.setFloatUniform("rimW", look.rim[0], 0f)
                    sh.setFloatUniform("rimSoft", look.rim[1])
                    sh.setFloatUniform("rimSide", look.rim[3], look.rim[4])
                    val fa = Math.toRadians(look.rim[6].toDouble())
                    sh.setFloatUniform("rim2", look.rim[5], 0f, kotlin.math.cos(fa).toFloat(), kotlin.math.sin(fa).toFloat())
                    val lipOn = 0f
                    sh.setFloatUniform("lipA", look.lips[0], look.lips[1], look.lips[2], look.lips[3] * lipOn)
                    sh.setFloatUniform("lipB", look.lips[4], look.lips[5], look.lips[6], look.lips[7] * lipOn)
                    sh.setFloatUniform("tint", base.red * a, base.green * a, base.blue * a, a)
                    drawOutline(outline, ShaderBrush(sh))
                } else if (shader != null) {
                    if (holder[0] !== bmp) {
                        holder[0] = bmp
                        holder[1] = BitmapShader(bmp.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    }
                    shader.setInputShader("img", holder[1] as BitmapShader)
                    shader.setFloatUniform("size", size.width, size.height)
                    // οι 4 γωνίες όπως φαίνονται ΤΩΡΑ στην οθόνη (με το εφέ σελίδας) → ακριβώς ό,τι είναι από πίσω
                    val h = mine?.let { c ->
                        runCatching {
                            val p0 = c.localToWindow(Offset.Zero); val p1 = c.localToWindow(Offset(size.width, 0f))
                            val p2 = c.localToWindow(Offset(size.width, size.height)); val p3 = c.localToWindow(Offset(0f, size.height))
                            squareToQuad(p0, p1, p2, p3)
                        }.getOrNull()
                    } ?: floatArrayOf(size.width, 0f, pos.x, 0f, size.height, pos.y, 0f, 0f, 1f)
                    shader.setFloatUniform("hx", h[0], h[1], h[2])
                    shader.setFloatUniform("hy", h[3], h[4], h[5])
                    shader.setFloatUniform("hz", h[6], h[7], h[8])
                    shader.setFloatUniform("k", Glass.scale)
                    shader.setFloatUniform("radius", radius)
                    val cap = capsule?.takeIf { it.size >= 11 }
                    shader.setFloatUniform("mode", if (cap != null) 1f else 0f)
                    val q = cap ?: FloatArray(11)
                    for (i in 0 until 5) shader.setFloatUniform("q$i", q[i * 2], q[i * 2 + 1])
                    shader.setFloatUniform("hw", q[10])
                    val thick = if (cap != null) cap[10] * 2f else minOf(size.width, size.height)
                    val bezel = minOf(18.dp.toPx(), thick / 2.2f)
                    shader.setFloatUniform("bezel", bezel)
                    shader.setFloatUniform("strength", Glass.refraction * 1.8f)
                    shader.setFloatUniform("tint", base.red * a, base.green * a, base.blue * a, a)
                    shader.setFloatUniform("rim", if (light) 0.14f else 0.07f + 0.05f * (1f - Glass.dark)) // πιο αχνή λάμψη από πάνω
                    drawOutline(outline, ShaderBrush(shader))
                } else {
                    // Android 12: χωρίς διάθλαση — μόνο το θολό κομμάτι + απόχρωση
                    val path = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
                    clipPath(path) {
                        val k = Glass.scale
                        drawImage(
                            bmp,
                            srcOffset = androidx.compose.ui.unit.IntOffset((pos.x * k).roundToInt(), (pos.y * k).roundToInt()),
                            srcSize = IntSize(max(1, (size.width * k).roundToInt()), max(1, (size.height * k).roundToInt())),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                        )
                    }
                    drawOutline(outline, base.copy(alpha = a))
                }
            } else drawOutline(outline, base.copy(alpha = (a + 0.25f).coerceAtMost(0.92f)))
            // λεπτή ακμή 1px (φωτεινή πάνω, σβήνει κάτω)
            if (edge) drawOutline(
                outline,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.03f))),
                style = Stroke(1.dp.toPx())
            )
        }
}

private val Float.dp get() = androidx.compose.ui.unit.Dp(this)
private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())


/** Ομογραφία μοναδιαίου τετραγώνου → τετράπλευρο (Heckbert). Γραμμές: [a b c; d e f; g h 1] */
internal fun squareToQuad(p0: Offset, p1: Offset, p2: Offset, p3: Offset): FloatArray {
    val dx1 = p1.x - p2.x; val dx2 = p3.x - p2.x; val dx3 = p0.x - p1.x + p2.x - p3.x
    val dy1 = p1.y - p2.y; val dy2 = p3.y - p2.y; val dy3 = p0.y - p1.y + p2.y - p3.y
    if (kotlin.math.abs(dx3) < 1e-3f && kotlin.math.abs(dy3) < 1e-3f) {
        return floatArrayOf(p1.x - p0.x, p3.x - p0.x, p0.x, p1.y - p0.y, p3.y - p0.y, p0.y, 0f, 0f, 1f)
    }
    val det = dx1 * dy2 - dx2 * dy1
    val g = (dx3 * dy2 - dx2 * dy3) / det
    val h = (dx1 * dy3 - dx3 * dy1) / det
    return floatArrayOf(
        p1.x - p0.x + g * p1.x, p3.x - p0.x + h * p3.x, p0.x,
        p1.y - p0.y + g * p1.y, p3.y - p0.y + h * p3.y, p0.y,
        g, h, 1f
    )
}

/** true στο dock και στην αρχική σελίδα: το γυαλί εκεί δείχνει και τα εικονίδια από πίσω */
val LocalGlassSeesIcons = androidx.compose.runtime.compositionLocalOf { false }
