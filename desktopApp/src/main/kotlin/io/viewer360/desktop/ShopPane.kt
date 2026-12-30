package io.viewer360.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

internal class ShopState(private val scope: CoroutineScope) {
    val service = Ivicar()
    var index by mutableStateOf<ShopIndex?>(null)
    var local by mutableStateOf(emptySet<String>())
    var search by mutableStateOf("")
    var section by mutableStateOf<String?>(null)
    var progress by mutableStateOf<UiMessage?>(null)
    var message by mutableStateOf<UiMessage?>(null)
    private var task: Job? = null

    suspend fun initialize() {
        if (!service.cached) {
            message = Language::catalogPrompt
            return
        }
        try {
            val (items, files) = withContext(Dispatchers.IO) { service.localIndex() to service.localIds() }
            index = items
            local = files
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = Language::catalogFailed
        }
    }

    fun cancel() { task?.cancel() }

    private fun start(work: suspend CoroutineScope.() -> Unit) {
        if (task?.isActive == true) return
        message = null
        progress = Language::preparing
        task = scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                message = Language::stopped
                throw e
            } catch (e: Exception) {
                message = if (e is ShopError) { lang -> lang.diagnostic(e.message.orEmpty()) } else Language::downloadFailed
            } finally {
                progress = null
            }
        }
    }

    fun refresh() = start {
        val updated = withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            service.refresh { done, total ->
                job.ensureActive()
                progress = { it.refreshing(done, total) }
            }
        }
        index = updated
        if (section !in updated.sections) section = null
        local = withContext(Dispatchers.IO) { service.localIds() }
        message = Language::catalogUpdated
    }

    fun downloadAll() = start {
        val missing = index?.offers.orEmpty().filter { it.id !in local }
        val failed = mutableListOf<String>()
        for ((i, offer) in missing.withIndex()) {
            ensureActive()
            progress = { it.downloading(i + 1, missing.size) }
            try {
                withContext(Dispatchers.IO) { service.load(offer) }
                local = local + offer.id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed += offer.id
            }
        }
        message = { lang ->
            if (failed.isEmpty()) lang.allArchives
            else "${lang.failedDownloads(failed.size)} · ${failed.take(3).joinToString()}"
        }
    }
}

@Composable
internal fun ShopPane(shop: ShopState, activeId: String?, open: (Offer) -> Unit) {
    val lang = LocalLanguage.current
    val all = shop.index?.offers.orEmpty()
    val missing = all.count { it.id !in shop.local }
    val visible = remember(shop.index, shop.search, shop.section) {
        all.filter { (shop.section == null || it.section == shop.section) && it.matches(shop.search) }
    }
    val list = rememberLazyListState()
    LaunchedEffect(shop.search, shop.section) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("IVICAR", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(lang.downloaded(all.size - missing, all.size), color = Mint, fontSize = 13.sp)
        }
        OutlinedTextField(shop.search, { shop.search = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), shape = Shape,
            placeholder = { Text(lang.searchCatalog, color = Muted, fontSize = 14.sp) },
            trailingIcon = if (shop.search.isNotEmpty()) {{
                Text("×", color = Muted, fontSize = 21.sp,
                    modifier = Modifier.clickable { shop.search = "" }.padding(9.dp))
            }} else null,
            colors = TextFieldDefaults.outlinedTextFieldColors(
                textColor = Foreground, unfocusedBorderColor = Color(0xff667588)))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                var menu by remember { mutableStateOf(false) }
                Action((shop.section ?: lang.allMakes) + "  ▾", modifier = Modifier.fillMaxWidth()) { menu = true }
                DropdownMenu(menu, { menu = false }, Modifier.heightIn(max = 350.dp).width(206.dp)) {
                    for (name in listOf(null) + shop.index?.sections.orEmpty()) {
                        DropdownMenuItem(onClick = { shop.section = name; menu = false }) {
                            Text(name ?: lang.allMakes, color = if (shop.section == name) Mint else Foreground)
                        }
                    }
                }
            }
            Text(lang.matches(visible.size), fontSize = 13.sp, color = Muted)
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (shop.index != null && visible.isEmpty()) item { Text(lang.noModels, color = Muted) }
                items(visible, key = { it.id }) { offer ->
                    val active = offer.id == activeId
                    Column(Modifier.fillMaxWidth().clip(Shape).background(if (active) Color(0xff1d403e) else Control)
                        .border(1.dp, if (active) Mint else Line, Shape)
                        .semantics { selected = active }
                        .clickable(role = Role.Button) { open(offer) }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(offer.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("ID ${offer.id}", color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            val label = when {
                                active -> lang.active
                                offer.id in shop.local -> lang.onDisk
                                else -> lang.download
                            }
                            Text(label, fontSize = 12.sp, color = if (!active && offer.id in shop.local) Muted else Mint)
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        val progress = shop.progress
        if (progress != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(progress(lang), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Action(lang.stop) { shop.cancel() }
            }
        } else {
            shop.message?.let { Text(it(lang), fontSize = 12.sp, color = Muted) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(lang.refresh, modifier = Modifier.weight(1f)) { shop.refresh() }
                Action(if (missing == 0 && all.isNotEmpty()) lang.allDownloaded else lang.downloadAll,
                    modifier = Modifier.weight(1f), emphasis = true, enabled = missing != 0) { shop.downloadAll() }
            }
        }
    }
}
