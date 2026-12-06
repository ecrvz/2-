package com.store.autopost.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.store.autopost.ai.Role
import com.store.autopost.core.Category
import com.store.autopost.data.ActiveEngineKind
import com.store.autopost.data.AiProvider
import com.store.autopost.data.BaseRule
import com.store.autopost.data.LearnedRule
import com.store.autopost.data.RuleKind
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

/** حد منتقي الصور والفيديو (كان 4). الحد الأقصى للنظام عادةً 100؛ تجاوزه يسبب IllegalArgumentException عند الفتح. */
private const val MAX_PICK = 50

@Composable
fun WorkspaceScreen(vm: AppViewModel, visible: Boolean) {
    val s by vm.settings.state.collectAsState()
    val ui by vm.ui.collectAsState()
    val active by vm.wa.activeChat.collectAsState()
    LaunchedEffect(s.group1, s.group2) { vm.wa.setAllowed(listOf(s.group1, s.group2)) }

    Column(if (visible) Modifier.fillMaxSize() else Modifier.size(0.dp)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(s.group1, s.group2).forEach { g ->
                val on = active?.trim()?.contains(g.trim(), ignoreCase = true) == true
                if (on) Button({ vm.wa.openGroup(g) }, Modifier.weight(1f)) { Text(g, maxLines = 1) }
                else OutlinedButton({ vm.wa.openGroup(g) }, Modifier.weight(1f)) { Text(g, maxLines = 1) }
            }
            OutlinedButton(onClick = {
                vm.wa.webView.evaluateJavascript("window.__sa && window.__sa.toggleSide && window.__sa.toggleSide()", null)
            }) { Text("📋 القائمة", fontSize = 12.sp) }
            OutlinedButton(onClick = { vm.wa.webView.reload() }) { Text("🔄", fontSize = 12.sp) }
        }
        ui.busy?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 13.sp)
        }
        ui.lastResult?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 13.sp) }
        AndroidView(
            factory = {
                (vm.wa.webView.parent as? ViewGroup)?.removeView(vm.wa.webView)
                vm.wa.webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                vm.wa.webView
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

@Composable
fun HistoryScreen(vm: AppViewModel) {
    val s by vm.settings.state.collectAsState()
    val entries by vm.history.state.collectAsState()
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LaunchedEffect(s.historyRetentionHours) { vm.history.updateRetentionHours(s.historyRetentionHours) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("الذاكرة المؤقتة للعمليات", style = MaterialTheme.typography.titleMedium)
                Text("تُحذف العمليات تلقائياً بعد ${s.historyRetentionHours} ساعة لتوفير مساحة التابلت", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            if (entries.isNotEmpty()) OutlinedButton(onClick = { vm.history.clearAll() }) { Text("مسح الكل الآن") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("مدة الحفظ:", fontSize = 12.sp)
            listOf(6 to "6 ساعات", 12 to "12 ساعة", 24 to "24 ساعة", 48 to "48 ساعة", 168 to "7 أيام").forEach { (h, label) ->
                FilterChip(
                    selected = s.historyRetentionHours == h,
                    onClick = { vm.settings.update { it.copy(historyRetentionHours = h) }; vm.history.updateRetentionHours(h) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
        }
        HorizontalDivider()
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد عمليات محفوظة في الذاكرة المؤقتة حالياً.", color = MaterialTheme.colorScheme.outline)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.id }) { e ->
                    val remHours = e.remainingHours(s.historyRetentionHours)
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("القناة: ${e.targetCategory.ar}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                Text("${e.status} • يُحذف خلال $remHours ساعة", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            Text(fmt.format(Date(e.createdAtMillis)), fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            Surface(tonalElevation = 2.dp, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                SelectionContainer { Text(e.formattedText, Modifier.padding(10.dp), fontSize = 13.sp) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { vm.history.deleteEntry(e.id) }) { Text("حذف") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsState()
    var input by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(listOf<Uri>()) }
    var showPinnedView by remember { mutableStateOf(false) }
    var selectedPinGroup by remember { mutableStateOf<String?>(null) }
    var newChatDialog by remember { mutableStateOf(false) }
    var renameDialogSession by remember { mutableStateOf<ChatSessionRecord?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { picked = it }
    val list = rememberLazyListState()
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val activeSession = ui.sessions.firstOrNull { it.id == ui.activeSessionId }

    LaunchedEffect(ui.chat.size, ui.chat.lastOrNull()?.text?.length) {
        if (ui.chat.isNotEmpty() && !showPinnedView) list.scrollToItem(ui.chat.lastIndex)
    }

    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = !showPinnedView && ui.chatMode == ChatMode.GENERAL,
                onClick = { showPinnedView = false; vm.setChatMode(ChatMode.GENERAL) },
                label = { Text("💬 دردشة عامة", fontSize = 12.sp) }
            )
            FilterChip(
                selected = !showPinnedView && ui.chatMode == ChatMode.PRODUCTS,
                onClick = { showPinnedView = false; vm.setChatMode(ChatMode.PRODUCTS) },
                label = { Text("🛍️ قسم المنتجات", fontSize = 12.sp) }
            )
            FilterChip(
                selected = showPinnedView,
                onClick = { showPinnedView = true },
                label = { Text("📌 المثبتة (${ui.pinnedMessages.size})", fontSize = 12.sp) }
            )
            Spacer(Modifier.weight(1f))
            if (!showPinnedView) {
                OutlinedButton(onClick = { newChatDialog = true }) { Text("+ جديدة", fontSize = 11.sp) }
                activeSession?.let { cur -> TextButton(onClick = { renameDialogSession = cur }) { Text("✏️", fontSize = 11.sp) } }
            }
        }

        if (showPinnedView) {
            val groups = ui.pinnedMessages.map { it.sessionTitle }.distinct()
            if (groups.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChip(selected = selectedPinGroup == null, onClick = { selectedPinGroup = null }, label = { Text("الكل (${ui.pinnedMessages.size})", fontSize = 11.sp) }) }
                    items(groups) { g ->
                        val count = ui.pinnedMessages.count { it.sessionTitle == g }
                        FilterChip(selected = selectedPinGroup == g, onClick = { selectedPinGroup = g }, label = { Text("📁 $g ($count)", fontSize = 11.sp) })
                    }
                }
            }
            HorizontalDivider()
            val visiblePins = if (selectedPinGroup == null) ui.pinnedMessages else ui.pinnedMessages.filter { it.sessionTitle == selectedPinGroup }
            if (visiblePins.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("لا توجد رسائل مثبتة بعد. اضغطي على «📌 تثبيت للأبد» تحت أي رسالة لحفظها هنا.", color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    visiblePins.groupBy { it.sessionTitle }.forEach { (groupTitle, itemsInGroup) ->
                        item(key = "hdr_$groupTitle") {
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("📁 مجموعة: $groupTitle (${itemsInGroup.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                TextButton(onClick = { vm.deletePinnedGroup(groupTitle) }) { Text("حذف المجموعة", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
                            }
                        }
                        items(itemsInGroup, key = { it.id }) { pin ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(if (pin.isUser) "👤 رسالتكِ" else "🤖 رد المساعد", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                                        Text(fmt.format(Date(pin.pinnedAt)), fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                    }
                                    Surface(tonalElevation = 2.dp, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        SelectionContainer { Text(pin.text, Modifier.padding(10.dp), fontSize = 13.sp) }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = { vm.deletePinnedMessage(pin.id) }) { Text("🗑️ إلغاء التثبيت", fontSize = 11.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                items(ui.sessions, key = { it.id }) { sess ->
                    InputChip(
                        selected = sess.id == ui.activeSessionId,
                        onClick = { vm.selectSession(sess.id) },
                        label = { Text("${sess.title} (${sess.messages.size})", fontSize = 11.sp) },
                        trailingIcon = if (ui.sessions.size > 1) {
                            { TextButton(onClick = { vm.deleteSession(sess.id) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(20.dp)) { Text("✕", fontSize = 10.sp) } }
                        } else null
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("«${activeSession?.title ?: ""}» • ${vm.llm.statusSummary(ui.model)}", Modifier.weight(1f), fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                if (ui.chat.isNotEmpty()) TextButton(onClick = vm::clearChat) { Text("مسح محتوى الدردشة", fontSize = 11.sp) }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ui.chat, key = { it.id }) { m ->
                    val mine = m.role == Role.USER
                    val isPinned = ui.pinnedMessages.any { it.id == m.id }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.Start else Alignment.End) {
                        Column(
                            Modifier.clip(RoundedCornerShape(12.dp))
                                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                                .padding(10.dp).widthIn(max = 560.dp)
                        ) {
                            if (m.thumbs.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                m.thumbs.forEach { Image(it.asImageBitmap(), null, Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop) }
                            }
                            if (m.attached > 1) Text("📎 ${m.attached} ملفاً (حُلّل الأول فقط)", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            SelectionContainer { Text(m.text.ifEmpty { "⏳ جاري المعالجة وتطبيق متطلبات المتجر…" }) }
                            if (m.text.isNotBlank()) {
                                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = { vm.togglePinMessage(m) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                                        Text(
                                            if (isPinned) "📌 مثبتة في «${activeSession?.title ?: ""}»" else "📌 تثبيت للأبد",
                                            fontSize = 11.sp,
                                            color = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (picked.isNotEmpty()) Text("📎 ${picked.size} ملف مرفق" + if (picked.size > 1) " — سيحلّل الذكاء الاصطناعي الأول فقط" else "", fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) { Text("📎") }
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text(if (ui.chatMode == ChatMode.PRODUCTS) "الصقي نص المنتج لتنسيقه وتحديد قناته…" else "اكتبي سؤالكِ (أو ابدئي بكلمة «منتج» لتنسيق منتج)…") }, maxLines = 4)
                if (ui.chatBusy) Button(onClick = vm::stopChat) { Text("إيقاف") }
                else Button(onClick = { vm.sendChat(input, picked); input = ""; picked = emptyList() }) { Text("إرسال") }
            }
        }
    }

    if (newChatDialog) {
        var title by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newChatDialog = false },
            title = { Text("إنشاء دردشة جديدة مستقلة") },
            text = { OutlinedTextField(title, { title = it }, label = { Text("اسم الدردشة") }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { Button(onClick = { vm.createNewSession(title); newChatDialog = false }) { Text("إنشاء") } },
            dismissButton = { TextButton(onClick = { newChatDialog = false }) { Text("إلغاء") } }
        )
    }
    renameDialogSession?.let { target ->
        var title by remember(target) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameDialogSession = null },
            title = { Text("تغيير اسم الدردشة") },
            text = { OutlinedTextField(title, { title = it }, label = { Text("الاسم الجديد") }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { Button(onClick = { vm.renameSession(target.id, title); renameDialogSession = null }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { renameDialogSession = null }) { Text("إلغاء") } }
        )
    }
}
@Composable
fun RulesScreen(vm: AppViewModel) {
    val st by vm.rules.state.collectAsState()
    var editBase by remember { mutableStateOf<BaseRule?>(null) }
    var editLearned by remember { mutableStateOf<LearnedRule?>(null) }
    var addDialog by remember { mutableStateOf(false) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("المتطلبات الأساسية", style = MaterialTheme.typography.titleMedium) }
        items(st.base, key = { it.id }) { r ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.title, style = MaterialTheme.typography.titleSmall)
                    Text(r.body, fontSize = 13.sp)
                    TextButton(onClick = { editBase = r }) { Text("تعديل") }
                }
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("المتطلبات المتعلمة وقائمة المصانع والكلمات", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = { addDialog = true }) { Text("+ إضافة مصنع/كلمة") }
            }
        }
        if (st.learned.isEmpty()) {
            item { Text("لا يوجد شيء بعد. ستظهر هنا المصانع والكلمات التركية التي تتعلمها تلقائياً أو تضيفينها.", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline) }
        }
        items(st.learned.sortedByDescending { it.createdAt }, key = { it.id }) { r ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${r.kind.ar}: ${r.key}" + if (r.value.isNotBlank()) "  ←  ${r.value}" else "", style = MaterialTheme.typography.titleSmall)
                        Text(fmt.format(Date(r.createdAt)) + if (r.note.isNotBlank()) "  •  ${r.note}" else "", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    TextButton(onClick = { editLearned = r }) { Text("تعديل") }
                    TextButton(onClick = { vm.rules.deleteLearned(r.id) }) { Text("حذف") }
                }
            }
        }
    }

    if (addDialog) {
        var kind by remember { mutableStateOf(RuleKind.FABRIC) }
        var key by remember { mutableStateOf("") }
        var value by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text("إضافة كلمة أو قماش أو مصنع") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(RuleKind.FABRIC, RuleKind.PRODUCT_TYPE, RuleKind.BRAND, RuleKind.EXTRA, RuleKind.IGNORED, RuleKind.FACTORY).forEach { k ->
                            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.ar, fontSize = 11.sp) })
                        }
                    }
                    OutlinedTextField(key, { key = it }, label = { Text("الكلمة في رسالة المورد") }, singleLine = true)
                    if (kind != RuleKind.FACTORY && kind != RuleKind.IGNORED) {
                        OutlinedTextField(value, { value = it }, label = { Text("الترجمة المعتمدة") }, singleLine = true)
                    }
                }
            },
            confirmButton = { Button(onClick = { if (key.isNotBlank()) vm.rules.learn(kind, key.trim(), value.trim(), "أُضيف يدوياً"); addDialog = false }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { addDialog = false }) { Text("إلغاء") } }
        )
    }
    editBase?.let { r ->
        var body by remember(r) { mutableStateOf(r.body) }
        AlertDialog(onDismissRequest = { editBase = null }, title = { Text(r.title) },
            text = { OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp)) },
            confirmButton = { Button(onClick = { vm.rules.updateBase(r.copy(body = body)); editBase = null }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { editBase = null }) { Text("إلغاء") } })
    }
    editLearned?.let { r ->
        var key by remember(r) { mutableStateOf(r.key) }
        var value by remember(r) { mutableStateOf(r.value) }
        AlertDialog(onDismissRequest = { editLearned = null }, title = { Text(r.kind.ar) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(key, { key = it }, label = { Text("الاسم / الكلمة") }, singleLine = true)
                    if (r.value.isNotEmpty() || (r.kind != RuleKind.FACTORY && r.kind != RuleKind.IGNORED)) {
                        OutlinedTextField(value, { value = it }, label = { Text("القيمة") }, singleLine = true)
                    }
                }
            },
            confirmButton = { Button(onClick = { vm.rules.updateLearned(r.copy(key = key.trim(), value = value.trim())); editLearned = null }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { editLearned = null }) { Text("إلغاء") } })
    }
}

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val s by vm.settings.state.collectAsState()
    val ui by vm.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var addKeyDialog by remember { mutableStateOf(false) }
    var addLocalDialog by remember { mutableStateOf(false) }
    var pendingLocalName by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val localFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            statusMsg = "⏳ جاري نسخ ملف الذكاء الاصطناعي المحلي إلى التطبيق..."
            vm.importLocalModel(pendingLocalName, uri) { res ->
                statusMsg = res.fold(
                    onSuccess = { "✅ تم إضافة وتفعيل النموذج المحلي: $it" },
                    onFailure = { "⚠️ فشل استيراد الملف: ${it.message}" }
                )
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("الوضع الليلي المريح للعين 🌙", style = MaterialTheme.typography.titleSmall)
            Switch(checked = ui.darkMode, onCheckedChange = vm::setDarkMode)
        }

        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("☁️ مفاتيح الذكاء الاصطناعي (API)", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { addKeyDialog = true }) { Text("+ إضافة مفتاح", fontSize = 12.sp) }
        }
        if (s.apiKeys.isEmpty()) {
            Text("لا توجد مفاتيح مضافة بعد. اضغطي على «+ إضافة مفتاح» لإضافة مفتاح Alibaba Qwen أو Google Gemini.", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        } else {
            s.apiKeys.forEach { entry ->
                val isSelected = s.activeEngineKind == ActiveEngineKind.CLOUD_API && s.activeApiKeyId == entry.id
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { vm.selectApiKey(entry.id); statusMsg = null },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = isSelected, onClick = { vm.selectApiKey(entry.id); statusMsg = null })
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, style = MaterialTheme.typography.titleSmall)
                            Text("${entry.resolvedProvider().ar}  •  ${entry.key.take(8)}••••", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        TextButton(onClick = { vm.deleteApiKey(entry.id) }) { Text("🗑️", fontSize = 14.sp) }
                    }
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("📱 الذكاء الاصطناعي المحلي (ملفات GGUF)", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { pendingLocalName = ""; addLocalDialog = true }) { Text("+ إضافة ملف محلي", fontSize = 12.sp) }
        }
        if (s.localModels.isEmpty()) {
            Text("لا توجد ملفات محلية مضافة. اضغطي على «+ إضافة ملف محلي» لاختيار ملف .gguf من ملفات التابلت وتسميته.", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        } else {
            s.localModels.forEach { lm ->
                val exists = File(lm.modelPath).exists()
                val isSelected = s.activeEngineKind == ActiveEngineKind.LOCAL_MODEL && s.activeLocalModelId == lm.id
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { vm.selectLocalModel(lm.id); statusMsg = null },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = isSelected, onClick = { vm.selectLocalModel(lm.id); statusMsg = null })
                        Column(Modifier.weight(1f)) {
                            Text(lm.name, style = MaterialTheme.typography.titleSmall)
                            Text(if (exists) "📄 ${lm.fileName}" else "⚠️ الملف غير موجود", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                        }
                        TextButton(onClick = { vm.deleteLocalModel(lm.id) }) { Text("🗑️", fontSize = 14.sp) }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !testing && vm.llm.hasApiKey(),
                onClick = {
                    testing = true
                    statusMsg = "⏳ جاري اختبار المحرك المفعّل حالياً..."
                    scope.launch {
                        val res = vm.llm.testConnection(ui.model)
                        testing = false
                        statusMsg = res.fold(
                            onSuccess = { "✅ يعمل بنجاح! الرد: $it" },
                            onFailure = { "⚠️ ${it.message}" }
                        )
                    }
                }
            ) { Text("🧪 اختبار المحرك المفعّل", fontSize = 12.sp) }
            Text(vm.llm.statusSummary(ui.model), fontSize = 11.sp, modifier = Modifier.weight(1f))
        }
        statusMsg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }

        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text("إعدادات الإرسال التلقائي والذاكرة المؤقتة", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = s.autoSendDelaySec.toString(),
            onValueChange = { v -> v.toIntOrNull()?.let { sec -> vm.settings.update { it.copy(autoSendDelaySec = sec) } } },
            label = { Text("مهلة العد التنازلي قبل الإرسال التلقائي بالثواني (افتراضي 7)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = s.historyRetentionHours.toString(),
            onValueChange = { v -> v.toIntOrNull()?.let { h -> vm.settings.update { it.copy(historyRetentionHours = h) }; vm.history.updateRetentionHours(h) } },
            label = { Text("مدة حفظ الذاكرة المؤقتة بالساعات (افتراضي 24)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text("مجموعتا واتساب وقنوات تيليجرام", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(s.group1, { v -> vm.settings.update { it.copy(group1 = v) } }, label = { Text("المجموعة 1") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(s.group2, { v -> vm.settings.update { it.copy(group2 = v) } }, label = { Text("المجموعة 2") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            s.botToken,
            { v -> vm.settings.update { it.copy(botToken = v) } },
            label = { Text("Telegram Bot Token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Category.entries.forEach { c ->
            OutlinedTextField(
                s.channels[c].orEmpty(),
                { v -> vm.settings.update { it.copy(channels = it.channels + (c to v)) } },
                label = { Text("${c.ar}  (‎-100… أو @channel)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (addKeyDialog) {
        var keyName by remember { mutableStateOf("") }
        var keyValue by remember { mutableStateOf("") }
        var provider by remember { mutableStateOf(AiProvider.AUTO) }
        AlertDialog(
            onDismissRequest = { addKeyDialog = false },
            title = { Text("إضافة مفتاح API جديد") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(keyName, { keyName = it }, label = { Text("تسمية المفتاح (مثال: كوين علي بابا)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AiProvider.entries.forEach { p ->
                            FilterChip(selected = provider == p, onClick = { provider = p }, label = { Text(p.ar, fontSize = 11.sp) })
                        }
                    }
                    OutlinedTextField(keyValue, { keyValue = it }, label = { Text("المفتاح (sk-... أو AIza...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = keyValue.isNotBlank(), onClick = {
                    vm.addApiKey(keyName, provider, keyValue)
                    statusMsg = null
                    addKeyDialog = false
                }) { Text("حفظ وتفعيل") }
            },
            dismissButton = { TextButton(onClick = { addKeyDialog = false }) { Text("إلغاء") } }
        )
    }

    if (addLocalDialog) {
        AlertDialog(
            onDismissRequest = { addLocalDialog = false },
            title = { Text("إضافة ملف ذكاء اصطناعي محلي") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pendingLocalName,
                        onValueChange = { pendingLocalName = it },
                        label = { Text("تسمية النموذج (مثال: Gemma 3 4B)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("بعد الضغط على «اختيار الملف»، حددي ملف .gguf من مجلد التنزيلات في جهازكِ.", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            },
            confirmButton = {
                Button(onClick = {
                    addLocalDialog = false
                    localFilePicker.launch(arrayOf("*/*"))
                }) { Text("📂 اختيار الملف (.gguf)") }
            },
            dismissButton = { TextButton(onClick = { addLocalDialog = false }) { Text("إلغاء") } }
        )
    }
}
