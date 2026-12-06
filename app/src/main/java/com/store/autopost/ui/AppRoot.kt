package com.store.autopost.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.store.autopost.ai.ModelId
import com.store.autopost.core.Category
import com.store.autopost.pipeline.ReviewDecision
import com.store.autopost.pipeline.ReviewDraft
import com.store.autopost.pipeline.WatermarkDecision
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(vm: AppViewModel) {
    val ui by vm.ui.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf(
        "مساحة العمل" to "🗂️",
        "الذاكرة المؤقتة" to "🕒",
        "الدردشة المباشرة" to "💬",
        "المتطلبات والذاكرة" to "🧠",
        "الإعدادات" to "⚙️"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("مساعد المتجر", fontSize = 17.sp) },
                actions = {
                    TextButton(onClick = { vm.setDarkMode(!ui.darkMode) }) {
                        Text(if (ui.darkMode) "☀️ نهاري" else "🌙 ليلي", fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                    ModelSwitch(ui.model, vm::setModel)
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("وضع الفترة التجريبية", fontSize = 10.sp, textAlign = TextAlign.Center)
                        Switch(checked = ui.trialMode, onCheckedChange = vm::setTrial)
                    }
                    Spacer(Modifier.width(6.dp))
                },
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Text(icon, fontSize = 18.sp) },
                        label = { Text(label, fontSize = 10.sp) }
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            WorkspaceScreen(vm, visible = tab == 0)
            when (tab) {
                1 -> HistoryScreen(vm)
                2 -> ChatScreen(vm)
                3 -> RulesScreen(vm)
                4 -> SettingsScreen(vm)
            }
        }
    }
    PromptHost(vm)
}

@Composable
fun ModelSwitch(current: ModelId, onChange: (ModelId) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Flash",
            fontSize = 11.sp,
            color = if (current == ModelId.GEMINI_FLASH) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
        Switch(
            checked = current == ModelId.GEMINI_PRO,
            onCheckedChange = { onChange(if (it) ModelId.GEMINI_PRO else ModelId.GEMINI_FLASH) }
        )
        Text(
            "Pro",
            fontSize = 11.sp,
            color = if (current == ModelId.GEMINI_PRO) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
fun PromptHost(vm: AppViewModel) {
    val p = vm.ui.collectAsState().value.prompt ?: return
    when (p) {
        is Prompt.Watermark -> AlertDialog(
            onDismissRequest = {},
            title = { Text("تنبيه: حساب/شعار على الوسائط") },
            text = { Text("تم رصد اسم/شعار على الوسائط: ${p.name}. هل هذا اسم مصنع (تجاهل وحفظ للمستقبل) أم حساب متجر خارجي؟") },
            confirmButton = { Button(onClick = { p.d.complete(WatermarkDecision.SaveFactory) }) { Text("حفظ كمصنع في القائمة البيضاء") } },
            dismissButton = { OutlinedButton(onClick = { p.d.complete(WatermarkDecision.External) }) { Text("تنبيه: حساب خارجي - إيقاف/تعديل") } },
        )
        is Prompt.Clarify -> {
            var free by remember(p) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { p.d.complete(null) },
                title = { Text("سؤال توضيحي") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(p.question)
                        if (p.free) OutlinedTextField(free, { free = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        else p.options.forEach { o -> OutlinedButton(onClick = { p.d.complete(o) }, modifier = Modifier.fillMaxWidth()) { Text(o) } }
                    }
                },
                confirmButton = { if (p.free) Button(onClick = { p.d.complete(free) }, enabled = free.isNotBlank()) { Text("تأكيد") } },
                dismissButton = { TextButton(onClick = { p.d.complete(null) }) { Text("إلغاء") } },
            )
        }
        is Prompt.Review -> ReviewDialog(p.draft, onDecision = { p.d.complete(it) })
        is Prompt.AutoCountdown -> AutoCountdownDialog(p)
    }
}

@Composable
fun AutoCountdownDialog(p: Prompt.AutoCountdown) {
    var remaining by remember(p) { mutableIntStateOf(p.seconds) }
    var switchToManualEdit by remember(p) { mutableStateOf(false) }

    if (switchToManualEdit) {
        ReviewDialog(p.draft, onDecision = { p.d.complete(it) })
        return
    }

    LaunchedEffect(p, switchToManualEdit) {
        while (remaining > 0 && !switchToManualEdit) {
            delay(1000L)
            remaining--
        }
        if (remaining <= 0 && !switchToManualEdit && !p.d.isCompleted) {
            p.d.complete(ReviewDecision.Approve(p.draft.category, p.draft.text))
        }
    }

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.88f),
        title = { Text("⏱️ إرسال تلقائي خلال $remaining ثوانٍ") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p.draft.isDuplicate) {
                    Text("⚠️ تنبيه: هذه الرسالة نُشرت مسبقاً خلال الـ 24 ساعة الماضية!", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
                Text("القناة المستهدفة: «${p.draft.category.ar}»", style = MaterialTheme.typography.titleSmall)
                if (p.draft.note.isNotBlank()) Text(p.draft.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                LinearProgressIndicator(
                    progress = { remaining.toFloat() / p.seconds.coerceAtLeast(1).toFloat() },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("الرسالة بعد المعالجة:", style = MaterialTheme.typography.labelMedium)
                Surface(tonalElevation = 2.dp, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(p.draft.text, modifier = Modifier.padding(12.dp), fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { switchToManualEdit = true }) { Text("إيقاف المؤقت وتعديل") }
                OutlinedButton(onClick = { p.d.complete(ReviewDecision.Approve(p.draft.category, p.draft.text)) }) { Text("إرسال فوري") }
            }
        },
        dismissButton = {
            TextButton(onClick = { p.d.complete(ReviewDecision.Cancel) }) { Text("إلغاء النشر") }
        }
    )
}

@Composable
fun ReviewDialog(draft: ReviewDraft, onDecision: (ReviewDecision) -> Unit) {
    var cat by remember(draft) { mutableStateOf(draft.category) }
    var text by remember(draft) { mutableStateOf(draft.text) }
    var menu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        title = { Text("مراجعة قبل النشر") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (draft.isDuplicate) {
                    Text("⚠️ تنبيه: تم نشر هذه الرسالة مسبقاً في الذاكرة المؤقتة!", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
                if (draft.note.isNotBlank()) Text(draft.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                Text("القناة المستهدفة", style = MaterialTheme.typography.labelMedium)
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text("${cat.ar}  ▾") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        Category.entries.forEach { c -> DropdownMenuItem(text = { Text(c.ar) }, onClick = { cat = c; menu = false }) }
                    }
                }
                Text("ترتيب الوسائط: الصور أولاً ثم الفيديوهات (🔇 = الصوت محذوف)", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(draft.thumbs) { t ->
                        Box(Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
                            t.bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            if (t.isVideo) Text("🔇 ▶", Modifier.align(Alignment.BottomStart).padding(4.dp), fontSize = 14.sp)
                        }
                    }
                }
                Text("النص (قابل للتعديل)", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
            }
        },
        confirmButton = { Button(onClick = { onDecision(ReviewDecision.Approve(cat, text)) }) { Text("موافقة ونشر") } },
        dismissButton = { TextButton(onClick = { onDecision(ReviewDecision.Cancel) }) { Text("إلغاء") } }
    )
}
