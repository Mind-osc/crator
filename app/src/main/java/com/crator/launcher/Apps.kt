package com.crator.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.text.Normalizer

class IconData(val raw: ImageBitmap, val full: ImageBitmap?, val mono: ImageBitmap?) {
    /**
     * Εικονίδια πακέτων που έχουν δικό τους γεμάτο σχήμα (κύκλο/τετράγωνο) μέσα σε διάφανο περιθώριο:
     * βρίσκουμε πόσο απέχει η άκρη του σχήματος από το κέντρο και το χρώμα κοντά στην άκρη,
     * ώστε το «σώμα» πίσω να παίρνει το ίδιο χρώμα και το εικονίδιο να μεγαλώνει ως την άκρη του.
     * null = το εικονίδιο είναι σκέτο σχέδιο σε διάφανο φόντο (μένει το κανονικό σώμα).
     */
    val fill: IconFill? by lazy { runCatching { analyseFill(raw.asAndroidBitmap()) }.getOrNull() }
    /**
     * Οπτικό κέντρο: πολλά packs ζωγραφίζουν σκιά ΚΑΤΩ από το σχήμα, οπότε το σχήμα κάθεται ψηλότερα από το κέντρο.
     * Κλάσμα του ύψους (θετικό = το συμπαγές σώμα είναι πιο κάτω) — μετράμε μόνο ό,τι είναι σχεδόν αδιαφανές.
     */
    val opticalDy: Float by lazy { runCatching { opticalOffset(raw.asAndroidBitmap()) }.getOrDefault(0f) }
}

private fun opticalOffset(b: Bitmap): Float {
    val w = b.width; val h = b.height
    val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
    var top = -1; var bottom = -1
    for (y in 0 until h) {
        var solid = 0
        for (x in 0 until w) if ((px[y * w + x] ushr 24) >= 200) solid++
        if (solid >= w / 20) { if (top < 0) top = y; bottom = y }
    }
    if (top < 0) return 0f
    val dy = ((top + bottom) / 2f - (h - 1) / 2f) / h
    // μόνο μικρές διορθώσεις (σκιά/περιθώριο), όχι σχέδια που είναι επίτηδες ψηλά
    return if (kotlin.math.abs(dy) < 0.005f) 0f else dy.coerceIn(-0.08f, 0.08f)
}

class IconFill(val color: Int, val scale: Float)

private fun analyseFill(b: Bitmap): IconFill? {
    val w = b.width; val h = b.height
    val cx = w / 2f; val cy = h / 2f; val half = minOf(w, h) / 2f
    val n = 24
    val edges = FloatArray(n)
    for (i in 0 until n) {
        val a = i * 2.0 * Math.PI / n
        val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
        // από το κέντρο προς τα έξω: πού σταματάει το αδιαφανές σχήμα;
        var r = half * 0.3f
        while (r < half) {
            val x = (cx + dx * r).toInt().coerceIn(0, w - 1); val y = (cy + dy * r).toInt().coerceIn(0, h - 1)
            if ((b.getPixel(x, y) ushr 24) < 140) break
            r += 1f
        }
        edges[i] = r
    }
    edges.sort()
    val re = edges[n / 2] // διάμεσος: αγνοεί μικρές προεξοχές
    // γεμάτο σχήμα μόνο αν ΣΧΕΔΟΝ όλες οι ακτίνες φτάνουν μακριά (αλλιώς είναι σχέδιο σε διάφανο)
    if (edges[2] < half * 0.62f || re < half * 0.7f) return null
    // χρώμα: μέσος όρος σε δαχτυλίδι λίγο μέσα από την άκρη
    var rs = 0L; var gs = 0L; var bs = 0L; var c = 0
    for (i in 0 until 48) {
        val a = i * 2.0 * Math.PI / 48; val r = re * 0.9f
        val x = (cx + Math.cos(a).toFloat() * r).toInt().coerceIn(0, w - 1); val y = (cy + Math.sin(a).toFloat() * r).toInt().coerceIn(0, h - 1)
        val p = b.getPixel(x, y)
        if ((p ushr 24) < 200) continue
        rs += (p shr 16) and 255; gs += (p shr 8) and 255; bs += p and 255; c++
    }
    if (c < 12) return null
    val col = (0xFF shl 24) or ((rs / c).toInt() shl 16) or ((gs / c).toInt() shl 8) or (bs / c).toInt()
    return IconFill(col, (half / re) * 1.03f) // λίγο παραπάνω: κρύβει τη θολή (antialiased) άκρη
}

class AppInfo(
    val component: ComponentName,
    val label: String,
    val originalLabel: String,
    val key: String,
    val icon: IconData,
    val user: UserHandle
) {
    /** Για αναζήτηση/ταξινόμηση: υπολογίζεται μία φορά, όχι σε κάθε πλήκτρο */
    val normLabel: String = label.norm()
}

private val MARKS = Regex("\\p{Mn}+")
fun String.norm(): String = MARKS.replace(Normalizer.normalize(lowercase(), Normalizer.Form.NFD), "")

// 168px αρκεί για εικονίδια ως ~60dp· κάθε bitmap = ~110KB, οπότε φτιάχνουμε ΜΟΝΟ όσα χρειάζονται
private const val S = 168

class AppRepository(private val context: Context, private val prefs: Prefs) {
    val apps = mutableStateOf<List<AppInfo>>(emptyList())
    val launcherApps: LauncherApps = context.getSystemService(LauncherApps::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var cacheJob: Job? = null
    private val mutex = Mutex()
    var pack: IconPack? = null
        private set
    var onLoaded: (() -> Unit)? = null
    /** Καινούργιες εφαρμογές (νέα εγκατάσταση, όχι ενημέρωση): για συντόμευση στην αρχική */
    var onNewApps: ((List<AppInfo>) -> Unit)? = null

    /** Μετά την ανανέωση της λίστας: όσες εφαρμογές του πακέτου δεν υπήρχαν πριν → νέες */
    private fun announceNew(pkg: String, before: Set<String>) {
        scope.launch {
            mutex.withLock { } // περιμένει να τελειώσει η ανανέωση που ξεκίνησε πριν
            val added = apps.value.filter { it.component.packageName == pkg && it.key !in before }
            if (added.isNotEmpty()) onNewApps?.invoke(added)
        }
    }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) = refresh(listOfNotNull(packageName))
        override fun onPackageAdded(packageName: String?, user: UserHandle?) {
            // λίστα ΠΡΙΝ την ανανέωση· άδεια = ακόμα φορτώνει, δεν ξέρουμε τι είναι «νέο»
            val before = apps.value.map { it.key }.toSet()
            refresh(listOfNotNull(packageName))
            if (packageName != null && before.isNotEmpty()) announceNew(packageName, before)
        }
        override fun onPackageChanged(packageName: String?, user: UserHandle?) = refresh(listOfNotNull(packageName))
        override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = refresh(packageNames?.toList().orEmpty())
        override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = refresh(packageNames?.toList().orEmpty())
    }

    init {
        launcherApps.registerCallback(callback)
    }

    fun dispose() {
        runCatching { launcherApps.unregisterCallback(callback) }
        scope.cancel()
    }

    fun load() {
        job?.cancel()
        job = scope.launch { mutex.withLock {
            // Ψυχρή εκκίνηση (π.χ. το σύστημα έκλεισε τον launcher για μνήμη): τα εικονίδια
            // εμφανίζονται αμέσως από τον δίσκο, μετά ανανεώνονται στο παρασκήνιο
            if (apps.value.isEmpty()) {
                val cached = withContext(Dispatchers.IO) { runCatching { readCache() }.getOrNull() }
                if (!cached.isNullOrEmpty()) apps.value = cached
            }
            val list = withContext(Dispatchers.Default) { query() }
            apps.value = list
            onLoaded?.invoke()
            scheduleCacheWrite(0)
        } }
    }

    /** Μόνο τα πακέτα που άλλαξαν ξαναφτιάχνουν εικονίδια, όχι όλη η λίστα */
    fun refresh(packages: Collection<String>) {
        if (packages.isEmpty() || job?.isActive == true || prefs.iconPack in packages) { load(); return }
        scope.launch { mutex.withLock {
            val fresh = withContext(Dispatchers.Default) { packages.flatMap { queryPackage(it) } }
            apps.value = (apps.value.filter { it.component.packageName !in packages } + fresh).sortedBy { it.normLabel }
            onLoaded?.invoke()
            scheduleCacheWrite(3000)
        } }
    }

    // Η εγγραφή όλων των PNG είναι βαριά: γίνεται μία φορά αφού ηρεμήσουν οι αλλαγές
    private fun scheduleCacheWrite(waitMs: Long) {
        cacheJob?.cancel()
        cacheJob = scope.launch {
            delay(waitMs)
            val list = apps.value
            withContext(Dispatchers.IO) { runCatching { writeCache(list) } }
        }
    }

    private fun cacheSig() = "v2|$S|${prefs.iconPack}|${prefs.iconShape == IconShape.Original}|${prefs.themedIcons}"
    private val cacheDir get() = java.io.File(context.cacheDir, "icons")

    private fun readCache(): List<AppInfo> {
        val idx = java.io.File(cacheDir, "index.tsv")
        if (!idx.exists()) return emptyList()
        val lines = idx.readLines()
        if (lines.firstOrNull()?.substringBeforeLast('|') != cacheSig()) return emptyList()
        val user = Process.myUserHandle()
        val labels = prefs.labels
        return lines.drop(1).mapIndexedNotNull { i, line ->
            val p = line.split('\t')
            if (p.size < 4) return@mapIndexedNotNull null
            val cn = ComponentName.unflattenFromString(p[0]) ?: return@mapIndexedNotNull null
            val bmp = android.graphics.BitmapFactory.decodeFile(java.io.File(cacheDir, "$i.png").path)?.asImageBitmap()
                ?: return@mapIndexedNotNull null
            val mono = if ('m' in p[3]) android.graphics.BitmapFactory.decodeFile(java.io.File(cacheDir, "${i}m.png").path)?.asImageBitmap() else null
            AppInfo(cn, labels[p[0]] ?: p[2], p[2], p[0], IconData(bmp, if ('f' in p[3]) bmp else null, mono), user)
        }
    }

    /** Πότε ενημερώθηκε ένα πακέτο: αλλάζει → μπορεί να άλλαξε και το εικονίδιο */
    private fun stamp(pkg: String): Long = runCatching {
        context.packageManager.getPackageInfo(pkg, 0).lastUpdateTime
    }.getOrDefault(0L)

    /**
     * Γράφει το cache ΜΟΝΟ αν άλλαξε κάτι (λίστα, ονόματα, ενημερώσεις εφαρμογών, icon pack, ρυθμίσεις).
     * Πριν: σε κάθε εκκίνηση ξαναγράφονταν όλα τα PNG (εκατοντάδες ms CPU + εγγραφές στη μνήμη).
     * Γράφεται σε προσωρινό φάκελο και μετά μετονομάζεται: αν κοπεί στη μέση, το παλιό cache μένει σωστό.
     */
    private fun writeCache(list: List<AppInfo>) {
        val stamps = HashMap<String, Long>()
        val sb = StringBuilder(cacheSig()).append('|').append(prefs.iconPack.takeIf { it.isNotBlank() }?.let { stamp(it) } ?: 0L).append('\n')
        list.forEach { a ->
            val flags = (if (a.icon.full != null) "f" else "") + (if (a.icon.mono != null) "m" else "") + "-"
            val st = stamps.getOrPut(a.component.packageName) { stamp(a.component.packageName) }
            sb.append(a.key).append('\t').append(a.label.replace('\t', ' ')).append('\t')
                .append(a.originalLabel.replace('\t', ' ')).append('\t').append(flags).append('\t')
                .append(st).append(':').append(prefs.iconOverrides[a.key].orEmpty().replace('\t', ' ')).append('\n')
        }
        val index = sb.toString()
        val dir = cacheDir
        val oldIdx = java.io.File(dir, "index.tsv")
        if (oldIdx.exists() && runCatching { oldIdx.readText() }.getOrNull() == index) return // τίποτα καινούριο

        val tmp = java.io.File(context.cacheDir, "icons.tmp")
        tmp.deleteRecursively(); tmp.mkdirs()
        list.forEachIndexed { i, a ->
            java.io.File(tmp, "$i.png").outputStream().use { a.icon.raw.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            a.icon.mono?.let { m -> java.io.File(tmp, "${i}m.png").outputStream().use { m.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        java.io.File(tmp, "index.tsv").writeText(index) // τελευταίο: χωρίς index το cache δεν διαβάζεται
        dir.deleteRecursively()
        if (!tmp.renameTo(dir)) tmp.deleteRecursively()
    }

    private fun query(): List<AppInfo> {
        val packName = prefs.iconPack
        pack = if (packName.isBlank()) null else IconPack.load(context, packName)
        return activities(null).sortedBy { it.normLabel }
    }

    private fun queryPackage(pkg: String): List<AppInfo> {
        if (pack == null && prefs.iconPack.isNotBlank()) pack = IconPack.load(context, prefs.iconPack)
        return activities(pkg)
    }

    private fun activities(pkg: String?): List<AppInfo> {
        val user = Process.myUserHandle()
        val labels = prefs.labels
        return launcherApps.getActivityList(pkg, user).mapNotNull { ai ->
            if (ai.componentName.packageName == context.packageName) return@mapNotNull null
            val key = ai.componentName.flattenToString()
            val orig = ai.label?.toString() ?: ai.componentName.packageName
            val icon = runCatching { buildIcon(ai, key) }.getOrNull() ?: return@mapNotNull null
            AppInfo(ai.componentName, labels[key] ?: orig, orig, key, icon, user)
        }
    }

    /** icon packs που χρησιμοποιούνται μόνο για μεμονωμένα εικονίδια ("pack|εικονίδιο") */
    private val otherPacks = HashMap<String, IconPack?>()
    fun packFor(pkg: String): IconPack? = synchronized(otherPacks) {
        if (pkg == pack?.pkgName) return pack
        otherPacks.getOrPut(pkg) { IconPack.load(context, pkg) }
    }

    private fun buildIcon(ai: LauncherActivityInfo, key: String): IconData {
        val over = prefs.iconOverrides[key]
        // εικονίδιο από οποιοδήποτε pack, ανεξάρτητα από το γενικό
        if (over != null && '|' in over) {
            val pk = over.substringBefore('|'); val name = over.substringAfter('|')
            packFor(pk)?.drawableByName(name)?.let { return IconData(it.toBitmap(S, S).asImageBitmap(), null, null) }
        }
        val p = pack
        if (p != null) {
            val d = (over?.takeIf { '|' !in it }?.let { p.drawableByName(it) }) ?: p.drawableFor(ai.componentName)
            if (d != null) return IconData(d.toBitmap(S, S).asImageBitmap(), null, null)
        }
        val d = ai.getIcon(0)
        // Εξοικονόμηση RAM: ένα bitmap ανά εφαρμογή (το raw και το full μοιράζονται το ίδιο όταν γίνεται),
        // το μονόχρωμο μόνο αν είναι ανοιχτά τα themed εικονίδια
        val original = prefs.iconShape == IconShape.Original
        var mono: ImageBitmap? = null
        if (Build.VERSION.SDK_INT >= 33 && prefs.themedIcons && d is AdaptiveIconDrawable) d.monochrome?.let { mono = renderLayers(null, it) }
        if (d is AdaptiveIconDrawable && !original) {
            val full = renderLayers(d.background, d.foreground)
            return IconData(full, full, mono)
        }
        return IconData(d.toBitmap(S, S).asImageBitmap(), null, mono)
    }

    private fun renderLayers(bg: Drawable?, fg: Drawable?): ImageBitmap {
        val bmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val inset = S / 4
        listOf(bg, fg).forEach { layer ->
            layer?.let { it.setBounds(-inset, -inset, S + inset, S + inset); it.draw(c) }
        }
        return bmp.asImageBitmap()
    }

    fun firstAppOf(pkg: String?): String? {
        if (pkg == null) return null
        return launcherApps.getActivityList(pkg, Process.myUserHandle()).firstOrNull()?.componentName?.flattenToString()
    }

    /** Προεπιλεγμένες εφαρμογές για το dock στην πρώτη εκκίνηση */
    fun defaultDock(): List<String> {
        val pm = context.packageManager
        fun pkgOf(i: Intent) = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            ?.takeIf { it != "android" }
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
        )
        return intents.mapNotNull { firstAppOf(pkgOf(it)) }.distinct()
    }

    // ---------- Shortcuts εφαρμογών ----------
    fun shortcuts(app: AppInfo): List<ShortcutInfo> = try {
        if (!launcherApps.hasShortcutHostPermission()) emptyList()
        else launcherApps.getShortcuts(
            LauncherApps.ShortcutQuery()
                .setPackage(app.component.packageName)
                .setActivity(app.component)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                ), app.user
        )?.take(5) ?: emptyList()
    } catch (e: Exception) { emptyList() }

    fun shortcutIcon(si: ShortcutInfo): ImageBitmap? = runCatching {
        launcherApps.getShortcutIconDrawable(si, context.resources.displayMetrics.densityDpi)
            ?.toBitmap(96, 96)?.asImageBitmap()
    }.getOrNull()

    fun startShortcut(si: ShortcutInfo) {
        runCatching { launcherApps.startShortcut(si, null, null) }
    }
}

class IconPack(private val res: Resources, private val pkg: String, private val map: Map<String, String>) {
    val pkgName: String get() = pkg
    fun drawableFor(cn: ComponentName): Drawable? = map[cn.flattenToString()]?.let { drawableByName(it) }

    fun drawableByName(name: String): Drawable? {
        val id = res.getIdentifier(name, "drawable", pkg)
        return if (id != 0) runCatching { res.getDrawable(id, null) }.getOrNull() else null
    }

    /** Όλα τα εικονίδια του pack: drawable.xml (λίστα του δημιουργού) + όσα αντιστοιχίζονται σε εφαρμογές */
    val drawableNames: List<String> by lazy {
        val all = LinkedHashSet<String>()
        runCatching {
            val id = res.getIdentifier("drawable", "xml", pkg)
            val parser: XmlPullParser = if (id != 0) res.getXml(id) else
                XmlPullParserFactory.newInstance().newPullParser().apply { setInput(res.assets.open("drawable.xml"), "utf-8") }
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && parser.name == "item") parser.getAttributeValue(null, "drawable")?.let { all += it }
                ev = parser.next()
            }
        }
        all += map.values
        all.filter { res.getIdentifier(it, "drawable", pkg) != 0 }.sorted()
    }

    companion object {
        private val ACTIONS = listOf(
            "org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.teslacoilsw.launcher.THEME",
            "com.gau.go.launcherex.theme", "com.anddoes.launcher.THEME", "com.fede.launcher.THEME_ICONPACK"
        )

        private val CATEGORIES = listOf(
            "com.anddoes.launcher.THEME", "com.fede.launcher.THEME_ICONPACK", "com.teslacoilsw.launcher.THEME",
            "com.novalauncher.category.CUSTOM_ICON_PICKER"
        )
        private val MORE_ACTIONS = listOf(
            "com.dlto.atom.launcher.THEME", "com.gridappsinc.launcher.theme.apk_action", "com.lge.launcher2.THEME",
            "com.sec.android.app.twlauncher.THEME", "com.zeroteam.zerolauncher.THEME", "ch.deletescape.lawnchair.ICONPACK",
            "app.lawnchair.icons.THEMED_ICON", "com.mobint.hololauncher.THEME", "com.tsf.shell.themes",
            "com.vivid.launcher.theme", "com.kk.launcher.THEMES", "home.solo.launcher.free.THEMES",
            "com.android.launcher.theme", "com.motorola.launcher.ICONPACK", "net.oneplus.launcher.icons.ACTION_PICK_ICON",
            "com.novalauncher.THEME_PICKER"
        )
        @Volatile var cached: List<Pair<String, String>>? = null
            private set

        /**
         * Όλα τα icon packs. Πολλά packs δηλώνουν μόνο κατηγορία ή δική τους ενέργεια, οπότε εκτός από τις γνωστές
         * ενέργειες/κατηγορίες ψάχνουμε σε ΚΑΘΕ εγκατεστημένη εφαρμογή για appfilter (xml ή assets) — αυτό είναι
         * που κάνει ένα APK icon pack, από όποιο κατάστημα κι αν ήρθε. Βαρύ: καλείται στο παρασκήνιο.
         */
        fun list(ctx: Context, refresh: Boolean = false): List<Pair<String, String>> {
            if (!refresh) cached?.let { return it }
            val pm = ctx.packageManager
            val out = LinkedHashMap<String, String>()
            (ACTIONS + MORE_ACTIONS).forEach { a ->
                runCatching {
                    pm.queryIntentActivities(Intent(a), 0).forEach { ri ->
                        out[ri.activityInfo.packageName] = ri.loadLabel(pm).toString()
                    }
                }
            }
            CATEGORIES.forEach { c ->
                runCatching {
                    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(c), 0).forEach { ri ->
                        out[ri.activityInfo.packageName] = ri.loadLabel(pm).toString()
                    }
                }
            }
            runCatching {
                pm.getInstalledApplications(0).forEach { ai ->
                    val pkg = ai.packageName
                    if (pkg in out || pkg == ctx.packageName) return@forEach
                    // συστημικές εφαρμογές δεν είναι icon packs: τις προσπερνάμε (γρηγορότερο)
                    if (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) return@forEach
                    val has = runCatching {
                        val res = pm.getResourcesForApplication(ai)
                        res.getIdentifier("appfilter", "xml", pkg) != 0 ||
                            runCatching { res.assets.open("appfilter.xml").close(); true }.getOrDefault(false)
                    }.getOrDefault(false)
                    if (has) out[pkg] = pm.getApplicationLabel(ai).toString()
                }
            }
            return out.map { it.key to it.value }.sortedBy { it.second.lowercase() }.also { cached = it }
        }

        fun load(ctx: Context, pkg: String): IconPack? = runCatching {
            val res = ctx.packageManager.getResourcesForApplication(pkg)
            val map = HashMap<String, String>()
            val id = res.getIdentifier("appfilter", "xml", pkg)
            val parser: XmlPullParser = if (id != 0) res.getXml(id) else {
                XmlPullParserFactory.newInstance().newPullParser().apply {
                    setInput(res.assets.open("appfilter.xml"), "utf-8")
                }
            }
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                    val comp = parser.getAttributeValue(null, "component")
                    val dr = parser.getAttributeValue(null, "drawable")
                    if (comp != null && dr != null && comp.startsWith("ComponentInfo{")) {
                        val inner = comp.removePrefix("ComponentInfo{").removeSuffix("}")
                        val parts = inner.split("/")
                        if (parts.size == 2) {
                            val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                            map["${parts[0]}/$cls"] = dr
                        }
                    }
                }
                ev = parser.next()
            }
            IconPack(res, pkg, map)
        }.getOrNull()
    }
}
