@file:OptIn(ExperimentalFoundationApi::class)

package com.crator.launcher

import android.graphics.Rect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Στοιχεία του συρταριού: φάκελος ή εφαρμογή */
private sealed interface DrawerEntry {
    val key: String
    class F(val id: String, val folder: Folder) : DrawerEntry { override val key = "f:$id" }
    class A(val app: AppInfo) : DrawerEntry { override val key = app.key }
    /** ανοιχτός φάκελος μέσα στο συρτάρι: τετράγωνο κάτω από τη σειρά του */
    class P(val id: String, val folder: Folder) : DrawerEntry { override val key = "p:$id" }
}

/** Λεπτή μπάρα αναζήτησης (ίδιο στυλ σε αρχική και συρτάρι) */
@Composable
fun SearchField(
    prefs: Prefs,
    query: String,
    onQuery: (String) -> Unit,
    placeholder: String,
    focus: FocusRequester?,
    onGo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val h = prefs.searchHeight.dp
    Row(
        modifier.fillMaxWidth().height(h)
            .smokedGlass(RoundedCornerShape(h / 2), alpha = prefs.searchOpacity / 100f, tint = Color(prefs.searchColor))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Search, null, tint = Color(prefs.searchTextColor), modifier = Modifier.size((h.value * 0.45f).dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(placeholder, color = Color(prefs.searchTextColor).copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 1)
            BasicTextField(
                query, onQuery, singleLine = true,
                textStyle = TextStyle(color = Smoke.pearl, fontSize = 14.sp, fontFamily = Manrope),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            )
        }
        if (query.isNotEmpty()) Icon(
            Icons.Rounded.Close, null, tint = Color(prefs.searchTextColor),
            modifier = Modifier.size((h.value * 0.45f).dp).clip(RoundedCornerShape(50)).clickable { onQuery("") }
        )
    }
}

@Composable
fun AppDrawer(
    apps: List<AppInfo>,
    prefs: Prefs,
    seed: String,
    searchMode: Boolean,
    byKey: Map<String, AppInfo>,
    onLaunch: (AppInfo, Rect?) -> Unit,
    onLong: (AppInfo) -> Unit,
    onFolder: (String, Rect?) -> Unit,
    onFolderLong: (String) -> Unit,
    onClose: () -> Unit,
    drag: DragState? = null,
    onPull: ((Float) -> Unit)? = null,
    onPullEnd: ((Float) -> Unit)? = null
) {
    if (searchMode) { SearchScreen(apps, prefs, seed, onLaunch, onLong, onClose); return }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { drag?.drawerSlots?.clear() } }
    val pullCb by rememberUpdatedState(onPull)
    val pullEndCb by rememberUpdatedState(onPullEnd)
    val hoverKey = drag?.let { d -> if (d.active && d.moved) (d.target() as? DropTarget.DrawerItem)?.key else null }
    val dragKey = drag?.let { d -> if (d.active && d.moved) d.item else null }
    var q by remember { mutableStateOf(seed) }
    val focus = remember { FocusRequester() }
    val openedAt = remember { System.currentTimeMillis() }
    val nq = q.norm().trim()
    val showSearch = prefs.drawerSearch || searchMode
    val folders = prefs.drawerFolders.mapNotNull { id -> prefs.folders[id]?.let { id to it } }
    val inFolders = folders.flatMap { it.second.apps }.toSet()
    val list: List<DrawerEntry> = remember(apps, nq, prefs.hidden, folders) {
        if (nq.isNotEmpty()) {
            apps.filter { it.key !in prefs.hidden && (it.normLabel.contains(nq) || it.component.packageName.contains(nq)) }
                .sortedBy { if (it.normLabel.startsWith(nq)) 0 else 1 }
                .map { DrawerEntry.A(it) }
        } else {
            folders.sortedBy { it.second.name.norm() }.map { DrawerEntry.F(it.first, it.second) } +
                apps.filter { it.key !in prefs.hidden && it.key !in inFolders }.map { DrawerEntry.A(it) }
        }
    }
    // Φάκελος που ανοίγει «μέσα» στο συρτάρι (σπρώχνει τα από κάτω), όχι φούσκα
    var openId by remember { mutableStateOf<String?>(null) }
    var folderCellH by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var shownId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(openId) {
        if (openId == null) { kotlinx.coroutines.delay(260); if (openId == null) shownId = null }
        else shownId = openId
    }
    LaunchedEffect(nq) { if (nq.isNotEmpty()) openId = null }
    val gridList: List<DrawerEntry> = run {
        val sid = shownId ?: return@run list
        val i = list.indexOfFirst { it is DrawerEntry.F && it.id == sid }
        if (i < 0) return@run list
        val f = (list[i] as DrawerEntry.F).folder
        val at = (((i / prefs.drawerCols) + 1) * prefs.drawerCols).coerceAtMost(list.size)
        list.toMutableList().also { it.add(at, DrawerEntry.P(sid, f)) }
    }
    val closeDrawer by rememberUpdatedState(onClose)
    val conn = remember {
        object : NestedScrollConnection {
            var acc = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.Drag && available.y > 0) {
                    acc += available.y
                    if (acc > 182f) { acc = 0f; closeDrawer() }
                } else if (available.y < 0) acc = 0f
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity { acc = 0f; return Velocity.Zero }
        }
    }
    LaunchedEffect(Unit) { if (showSearch && (prefs.drawerKeyboard || searchMode)) runCatching { focus.requestFocus() } }

    val search: @Composable () -> Unit = {
        if (showSearch) SearchField(
            prefs, q, { q = it }, "Αναζήτηση σε ${apps.size} εφαρμογές", focus,
            onGo = { (list.firstOrNull() as? DrawerEntry.A)?.let { onLaunch(it.app, null) } },
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
        )
    }

    // Swipe κάτω για κλείσιμο: το συρτάρι ακολουθεί το δάχτυλο όταν η λίστα είναι στην κορυφή
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val pull = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun atTop(): Boolean = if (prefs.drawerStyle == DrawerStyle.Grid)
        gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
    else listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0

    // Συμπαγές πάνελ κάτω (φτάνεται με το ένα χέρι)· πάτημα έξω = κλείσιμο
    Box(
        Modifier.fillMaxSize().statusBarsPadding().imePadding()
            .clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { closeDrawer() },
        contentAlignment = Alignment.BottomCenter
    ) {
    Column(
        Modifier
            .navigationBarsPadding()
            .padding(bottom = 10.dp)
            .fillMaxWidth(prefs.drawerWidth / 100f)
            .fillMaxHeight(prefs.drawerHeight / 100f)
            // πού είναι η κορυφή του πάνελ όταν είναι πλήρως ανοιχτό: εκεί «πιάνει» το δάχτυλο
            .onGloballyPositioned { if (kotlin.math.abs(DrawerGeom.shift) < 0.5f && pull.value == 0f) DrawerGeom.top = it.positionInWindow().y }
            .graphicsLayer {
                translationY = pull.value
                alpha = 1f - (pull.value / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f) * 0.6f
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    if (drag?.active == true || !atTop()) return@awaitEachGesture
                    val slop = viewConfiguration.touchSlop
                    val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    vt.addPosition(down.uptimeMillis, down.position)
                    var total = 0f
                    var pulled = 0f
                    var pulling = false
                    while (true) {
                        val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (drag?.active == true) { pulling = false; break }
                        if (!ch.pressed) break
                        val dy = ch.position.y - ch.previousPosition.y
                        vt.addPosition(ch.uptimeMillis, ch.position)
                        if (!pulling) {
                            total += dy
                            if (total > slop) { pulling = true; pulled = 0f }
                            else if (total < -slop) break
                        } else pulled += dy
                        if (pulling) {
                            ch.consume()
                            // 1:1: το συρτάρι κατεβαίνει ακριβώς όσο το δάχτυλο (ένα σημείο ελέγχου στη ρίζα)
                            val cb = pullCb
                            if (cb != null) cb(pulled.coerceAtLeast(-60f))
                            else scope.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) }
                        }
                    }
                    if (pulling) {
                        val vel = vt.calculateVelocity().y
                        val endCb = pullEndCb
                        if (endCb != null) endCb(vel)
                        else if (pull.value > size.height * 0.154f || vel > 1800f) closeDrawer()
                        else scope.launch { pull.animateTo(0f, Motion.lively(Motion.overlay)) }
                    }
                }
            }
            .shadow(30.dp, RoundedCornerShape(32.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .clip(RoundedCornerShape(32.dp))
            .then(if (Glass.enabled) Modifier.liquidGlass(RoundedCornerShape(32.dp), Color(prefs.drawerColor)) else Modifier
                .background(Color(prefs.drawerColor).copy(alpha = prefs.drawerOpacity / 100f))
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.05f), Color.Transparent)))
                .border(0.6.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(32.dp)))
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Box(
            Modifier.fillMaxWidth().height(16.dp).pointerInput(Unit) { // λαβή πιο κοντά στην κορυφή
                var t = 0f
                detectVerticalDragGestures(onDragStart = { t = 0f }, onDragEnd = { if (t > 56) closeDrawer() }) { c, dy -> t += dy; c.consume() }
            },
            contentAlignment = Alignment.Center
        ) { Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.35f))) }

        if (!prefs.drawerSearchBottom) search()

        val labelColor = Color(prefs.drawerLabelColor)
        if (prefs.drawerStyle == DrawerStyle.Grid) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(prefs.drawerCols),
                state = gridState,
                // τα εικονίδια ανεβαίνουν ως τη λαβή· το σβήσιμο φαίνεται μόνο όταν υπάρχει περιεχόμενο να κυλήσει
                modifier = Modifier.weight(1f).nestedScroll(conn).topCurveFade(topOn = { gridState.canScrollBackward }, bottomOn = { gridState.canScrollForward }),
                contentPadding = PaddingValues(6.dp, 8.dp, 6.dp, 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(
                    gridList, key = { _, it -> it.key },
                    span = { _, e -> androidx.compose.foundation.lazy.grid.GridItemSpan(if (e is DrawerEntry.P) maxLineSpan else 1) }
                ) { i, e ->
                    if (e is DrawerEntry.P) {
                        val fi = gridList.indexOfFirst { it is DrawerEntry.F && it.id == e.id }
                        InlineFolder(e.folder, byKey, prefs, openId == e.id, labelColor, col = if (fi >= 0) fi % prefs.drawerCols else -1, cellH = folderCellH,
                            onLaunch = { a, b -> onLaunch(a, b) }, onLong = onLong,
                            modifier = Modifier.animateItemPlacement().zIndex(-1f))
                        return@itemsIndexed
                    }
                    val hover by androidx.compose.animation.core.animateFloatAsState(if (hoverKey == e.key) 1f else 0f, Motion.lively(Motion.drag), label = "dh")
                    StaggerIn(
                        i,
                        Modifier.animateItemPlacement()
                            .onGloballyPositioned { c -> drag?.drawerSlots?.put(e.key, c.boundsInWindow()) }
                            .graphicsLayer { alpha = if (dragKey == e.key) 0.25f else 1f },
                        enabled = i < 28 && System.currentTimeMillis() - openedAt < 700
                    ) {
                        // ανοιχτός φάκελος: το εικονίδιο «δένει» με το τετράγωνο από κάτω (καρτέλα με ανάποδες καμπύλες)
                        val tab by androidx.compose.animation.core.animateFloatAsState(
                            if (e is DrawerEntry.F && openId == e.id) 1f else 0f, Motion.lively(Motion.sheet), label = "tab")
                        val col = i % prefs.drawerCols
                        val lastCol = col == prefs.drawerCols - 1
                        Box(
                            Modifier.fillMaxWidth().onSizeChanged { if (e is DrawerEntry.F) folderCellH = it.height },
                            contentAlignment = Alignment.TopCenter
                        ) {
                            if (hover > 0.01f) Box(
                                Modifier.padding(top = 2.dp).size(prefs.drawerIconSize.dp * 1.4f)
                                    .graphicsLayer { val sc = 0.6f + 0.4f * hover; scaleX = sc; scaleY = sc; alpha = hover; translationY = -prefs.iconSize.dp.toPx() * 0.12f }
                                    .smokedGlass(shapeFor(if (prefs.iconShape == IconShape.Original) IconShape.Circle else prefs.iconShape, prefs.iconCorner), alpha = 0.45f)
                            )
                            val pop = drag?.recent == e.key
                            Box(Modifier.graphicsLayer { val sc = 1f - 0.12f * hover; scaleX = sc; scaleY = sc }) {
                                when (e) {
                                    is DrawerEntry.A -> AppCell(e.app, prefs, prefs.drawerIconSize.dp, true, { onLaunch(e.app, it) }, { onLong(e.app) }, labelColor = labelColor)
                                    is DrawerEntry.F -> {
                                        val on by androidx.compose.animation.core.animateFloatAsState(if (openId == e.id) 1f else 0f, Motion.lively(Motion.sheet), label = "fo")
                                        FolderCell(e.folder, byKey, prefs, prefs.drawerIconSize.dp, true,
                                            { openId = if (openId == e.id) null else e.id }, { onFolderLong(e.id) }, pop = pop,
                                            modifier = Modifier.graphicsLayer { val sc = 1f + 0.04f * on; scaleX = sc; scaleY = sc },
                                            labelAlpha = { 1f - on })
                                    }
                                    else -> {}
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).nestedScroll(conn), state = listState, contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp)) {
                items(list, key = { it.key }) { e ->
                    Row(
                        Modifier.fillMaxWidth()
                            .onGloballyPositioned { c -> drag?.drawerSlots?.put(e.key, c.boundsInWindow()) }
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (hoverKey == e.key) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                            .combinedClickable(
                                onClick = { when (e) { is DrawerEntry.A -> onLaunch(e.app, null); is DrawerEntry.F -> onFolder(e.id, null); else -> {} } },
                                onLongClick = { when (e) { is DrawerEntry.A -> onLong(e.app); is DrawerEntry.F -> onFolderLong(e.id); else -> {} } }
                            )
                            .padding(10.dp).animateItemPlacement(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when (e) {
                            is DrawerEntry.A -> AppIcon(e.app, 40.dp, prefs)
                            is DrawerEntry.F -> FolderIcon(e.folder, byKey, prefs, 40.dp)
                            else -> {}
                        }
                        Spacer(Modifier.width(16.dp))
                        Text(
                            when (e) { is DrawerEntry.A -> e.app.label; is DrawerEntry.F -> e.folder.name; is DrawerEntry.P -> "" },
                            style = labelStyle(prefs, 18).copy(textAlign = TextAlign.Start, color = labelColor)
                        )
                    }
                }
            }
        }

        if (prefs.drawerSearchBottom) search()
    }
    }
}


/** Ανοιχτός φάκελος μέσα στο συρτάρι: απαλά πιο ανοιχτό τετράγωνο που ξεδιπλώνεται κάτω από τη σειρά του */
/** Γεωμετρία του συρταριού για το άνοιγμα με το δάχτυλο */
object DrawerGeom {
    /** κορυφή του πάνελ (px παραθύρου) σε πλήρες άνοιγμα· -1 = άγνωστη ακόμα */
    var top = -1f
    /** τρέχουσα μετατόπιση του συρταριού από την αρχική (graphicsLayer) */
    var shift = 0f
}

@Composable
private fun InlineFolder(
    f: Folder,
    byKey: Map<String, AppInfo>,
    prefs: Prefs,
    open: Boolean,
    labelColor: Color,
    col: Int = -1,
    cellH: Int = 0,
    onLaunch: (AppInfo, android.graphics.Rect?) -> Unit,
    onLong: (AppInfo) -> Unit,
    modifier: Modifier = Modifier
) {
    val state = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    state.targetState = open
    val tab by androidx.compose.animation.core.animateFloatAsState(if (open) 1f else 0f, Motion.lively(Motion.sheet), label = "tab")
    val cols = prefs.drawerCols.coerceAtLeast(1)
    val last = col == cols - 1
    val fill = Color.White.copy(alpha = 0.09f)
    // Η καρτέλα ζωγραφίζεται ΑΠΟ το τετράγωνο (ίδιο σύστημα συντεταγμένων → οι άκρες συμπίπτουν ακριβώς):
    // αγκαλιάζει το εικονίδιο του φακέλου με κενό g (ομόκεντρη γωνία) και κατεβαίνει με S-καμπύλη.
    // Στην πρώτη/τελευταία στήλη η πλευρά πέφτει ίσια, συνεχόμενη με την άκρη του τετραγώνου.
    Box(
        modifier.fillMaxWidth().drawBehind {
            if (tab <= 0.01f || col < 0 || cellH <= 0) return@drawBehind
            val inset = 2.dp.toPx()
            val cw = size.width / cols
            val s = prefs.drawerIconSize.dp.toPx()
            val cx = col * cw + cw / 2f
            val iconTop = -(cellH + 2.dp.toPx()) + 4.dp.toPx()
            val g = minOf(10.dp.toPx(), (cw - s) / 2f - 3.dp.toPx()).coerceAtLeast(4.dp.toPx())
            val left = if (col == 0) inset else cx - s / 2f - g
            val right = if (last) size.width - inset else cx + s / 2f + g
            val top = iconTop - g
            val r = s * 0.3f + g
            val reach = 18.dp.toPx()
            val c = fill.copy(alpha = fill.alpha * tab)
            val p = androidx.compose.ui.graphics.Path().apply {
                if (col == 0) moveTo(left, 0f) else {
                    moveTo(left - reach, 0f)
                    cubicTo(left - reach * 0.35f, 0f, left, -reach * 0.35f, left, -reach)
                }
                lineTo(left, top + r)
                cubicTo(left, top + r * 0.45f, left + r * 0.45f, top, left + r, top)
                lineTo(right - r, top)
                cubicTo(right - r * 0.45f, top, right, top + r * 0.45f, right, top + r)
                if (last) lineTo(right, 0f) else {
                    lineTo(right, -reach)
                    cubicTo(right, -reach * 0.35f, right + reach * 0.35f, 0f, right + reach, 0f)
                }
                close()
            }
            drawPath(p, c)
        }
    ) {
    androidx.compose.animation.AnimatedVisibility(
        state,
        modifier = Modifier.fillMaxWidth(),
        enter = androidx.compose.animation.expandVertically(Motion.lively(Motion.sheet), expandFrom = Alignment.Top) +
            androidx.compose.animation.fadeIn(Motion.lively(Motion.sheet)),
        exit = androidx.compose.animation.shrinkVertically(Motion.snappy(Motion.sheet), shrinkTowards = Alignment.Top) +
            androidx.compose.animation.fadeOut(Motion.snappy(Motion.sheet))
    ) {
        val apps = f.apps.mapNotNull { byKey[it] }
        val shape = RoundedCornerShape(
            topStart = if (col == 0) 0.dp else 24.dp, topEnd = if (last) 0.dp else 24.dp,
            bottomStart = 24.dp, bottomEnd = 24.dp
        )
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 6.dp)) {
            // ισομετρικό: κενό πάνω/κάτω = κενό εικονιδίου από την άκρη (μισό κελί − μισό εικονίδιο)
            val side = ((maxWidth / cols) - prefs.drawerIconSize.dp) / 2
            val v = (side - 2.dp).coerceAtLeast(4.dp)
            Column(
                Modifier.fillMaxWidth()
                    .clip(shape)
                    // γυαλί frost + prism (αν είναι ανοιχτό το γυαλί)· από πάνω το ίδιο ελαφρύ λευκό με την καρτέλα
                    .then(if (Glass.enabled && prefs.glassFolderMix) Modifier.liquidGlass(shape, Color(prefs.drawerColor), override = FOLDER_LOOK) else Modifier)
                    .background(fill)
                    .padding(vertical = v)
            ) {
                if (apps.isEmpty()) Text("Άδειος φάκελος", color = Smoke.mist, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
                apps.chunked(cols).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { a ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                                AppCell(a, prefs, prefs.drawerIconSize.dp, true, { onLaunch(a, it) }, { onLong(a) }, labelColor = labelColor)
                            }
                        }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    }
}


/**
 * Τα εικονίδια σβήνουν απαλά στο πάνω μέρος, ακολουθώντας τις καμπύλες του συρταριού
 * (οι γωνίες σβήνουν σε τόξο, όχι σε ίσια γραμμή).
 */
private fun Modifier.topCurveFade(radius: androidx.compose.ui.unit.Dp = 26.dp, fade: androidx.compose.ui.unit.Dp = 34.dp, topOn: () -> Boolean = { true }, bottomOn: () -> Boolean = { true }): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val r = radius.toPx().coerceAtMost(size.width / 2f).coerceAtMost(size.height / 2f)
        val f = fade.toPx().coerceAtMost(r)
        val dstIn = androidx.compose.ui.graphics.BlendMode.DstIn
        val stops = arrayOf(0f to Color.Black, ((r - f) / r).coerceAtLeast(0f) to Color.Black, 1f to Color.Transparent)
        // ίδιο σβήσιμο πάνω ΚΑΙ κάτω (καθρέφτης): μέση κάθετα, γωνίες σε τόξο
        for (bottom in booleanArrayOf(false, true)) {
            if (if (bottom) !bottomOn() else !topOn()) continue
            val y0 = if (bottom) size.height - r else 0f
            drawRect(
                if (bottom) Brush.verticalGradient(0f to Color.Black, 1f - f / r to Color.Black, 1f to Color.Transparent, startY = y0, endY = size.height)
                else Brush.verticalGradient(0f to Color.Transparent, f / r to Color.Black, 1f to Color.Black, startY = 0f, endY = r),
                topLeft = androidx.compose.ui.geometry.Offset(r, y0), size = androidx.compose.ui.geometry.Size(size.width - 2 * r, r), blendMode = dstIn
            )
            val cy = if (bottom) size.height - r else r
            for (cx in floatArrayOf(r, size.width - r)) {
                val left = if (cx < size.width / 2) 0f else size.width - r
                drawRect(
                    Brush.radialGradient(*stops, center = androidx.compose.ui.geometry.Offset(cx, cy), radius = r),
                    topLeft = androidx.compose.ui.geometry.Offset(left, y0), size = androidx.compose.ui.geometry.Size(r, r), blendMode = dstIn
                )
            }
        }
    }
