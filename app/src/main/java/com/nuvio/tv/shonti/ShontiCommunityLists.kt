package com.nuvio.tv.shonti

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.reshaped.livetv.LiveTvPillButton
import com.nuvio.tv.ui.reshaped.livetv.LiveTvTextField
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio community lists ("רשימות הקהילה", owner request 2026-12-04) and 👍 / 👎 on titles.
 *
 * Long press on a poster -> "📋 הוסף לרשימה" opens a picker with heEn("הרשימות שלי", "My lists") (made here or linked with the edit key)
 * and heEn("רשימות שאני משתתף בהן", "Lists I'm in") (joined with an invite code); ✓ marks lists that already hold the title, OK adds or
 * removes it. heEn("רשימה חדשה", "New list") and heEn("הצטרפות עם קוד", "Join with a code") sit at the bottom. The site side is shonti-nuvio.dev/lists
 * (/api/public/lists, /api/public/titles/rate).
 *
 * Every list known here (mine, joined) is shown as a home row through ONE add-on, /api/public/lists/<ids>/manifest.json,
 * which is swapped whenever the set changes. No accounts: the keys stay on this TV (SharedPreferences).
 */
object ShontiCommunityLists {
    private const val API = "https://shonti-nuvio.dev/api/public/lists"
    private const val RATE_API = "https://shonti-nuvio.dev/api/public/titles/rate"
    private const val PREFS = "shonti_community_lists"
    private const val KEY_LISTS = "lists" // JSON { id: { key, role, title } }
    private const val KEY_DEVICE = "device"
    private const val KEY_ADDON = "addon_url"

    data class Known(val id: String, val key: String, val role: String, val title: String)
    data class Target(val id: String, val type: String, val name: String)
    data class RemoteList(val id: String, val title: String, val itemIds: Set<String>)

    /** The poster the picker is open for (null = closed). */
    val pickerTarget = MutableStateFlow<Target?>(null)

    private val mutex = Mutex()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ListsEntryPoint {
        fun addonRepository(): com.nuvio.tv.domain.repository.AddonRepository
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun deviceId(context: Context): String {
        val p = prefs(context)
        return p.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().replace("-", "").also {
            p.edit().putString(KEY_DEVICE, it).apply()
        }
    }

    fun known(context: Context): List<Known> {
        val o = runCatching { JSONObject(prefs(context).getString(KEY_LISTS, "{}") ?: "{}") }.getOrDefault(JSONObject())
        return o.keys().asSequence().mapNotNull { id ->
            val e = o.optJSONObject(id) ?: return@mapNotNull null
            Known(id, e.optString("key"), e.optString("role", "member"), e.optString("title"))
        }.toList()
    }

    private fun saveKnown(context: Context, list: List<Known>) {
        val o = JSONObject()
        list.forEach { o.put(it.id, JSONObject().put("key", it.key).put("role", it.role).put("title", it.title)) }
        prefs(context).edit().putString(KEY_LISTS, o.toString()).apply()
    }

    // ---- network ----------------------------------------------------------------------------------------------------------------------

    private suspend fun request(url: String, body: JSONObject? = null): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                if (body != null) {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            try {
                if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode != 200) return@runCatching null
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /** The current content of the lists this TV knows (for the ✓ marks). */
    suspend fun fetchKnown(context: Context): List<RemoteList> {
        val ids = known(context).map { it.id }
        if (ids.isEmpty()) return emptyList()
        val res = request("$API/get?ids=${ids.joinToString(",")}") ?: return emptyList()
        val arr = res.optJSONArray("lists") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val l = arr.optJSONObject(i) ?: return@mapNotNull null
            val items = l.optJSONArray("items") ?: JSONArray()
            RemoteList(
                id = l.optString("id"),
                title = l.optString("title"),
                itemIds = (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optString("id") }.toSet(),
            )
        }
    }

    /** Adds or removes [target] in list [id]; true when stored. */
    suspend fun setInList(context: Context, id: String, target: Target, add: Boolean): Boolean {
        val k = known(context).firstOrNull { it.id == id } ?: return false
        val body = JSONObject().put("id", id).put("key", k.key)
        if (add) body.put("add", JSONArray().put(JSONObject().put("id", target.id).put("type", target.type)))
        else body.put("remove", JSONArray().put(target.id))
        return request("$API/edit", body)?.optBoolean("ok", false) == true
    }

    /** Makes a new list here (the edit key stays on this TV). Returns its id, or null. */
    suspend fun create(context: Context, title: String, collaborative: Boolean): String? {
        val res = request("$API/create", JSONObject().put("title", title).put("collaborative", collaborative).put("isPublic", true)) ?: return null
        if (!res.optBoolean("ok", false)) return null
        val list = res.optJSONObject("list") ?: return null
        val id = list.optString("id")
        mutex.withLock { saveKnown(context, known(context).filter { it.id != id } + Known(id, res.optString("editKey"), "owner", list.optString("title"))) }
        syncAddon(context)
        return id
    }

    /**
     * Joins or links a list with "<list id>-<code>" as shown on the site: an invite code makes this TV a member, the
     * edit key makes it the owner (a list made on the site). Returns the list title, or null when the code is wrong.
     */
    suspend fun join(context: Context, input: String): String? {
        val m = Regex("^\\s*([a-z2-9]{8})[\\s-]+([a-z2-9]{4,64})\\s*$").find(input.lowercase()) ?: return null
        val (id, code) = m.destructured
        val role = request("$API/check", JSONObject().put("id", id).put("key", code))?.optString("role")?.takeIf { it == "owner" || it == "member" } ?: return null
        val title = fetchTitle(id) ?: id
        mutex.withLock { saveKnown(context, known(context).filter { it.id != id } + Known(id, code, role, title)) }
        syncAddon(context)
        return title
    }

    private suspend fun fetchTitle(id: String): String? =
        request("$API/get?ids=$id")?.optJSONArray("lists")?.optJSONObject(0)?.optString("title")

    /** Keeps ONE add-on with every known list as a row; replaces the previous one when the set changed. */
    suspend fun syncAddon(context: Context) {
        val ids = known(context).map { it.id }.sorted()
        val want = if (ids.isEmpty()) null else "$API/${ids.joinToString(",")}/manifest.json"
        val p = prefs(context)
        val had = p.getString(KEY_ADDON, null)
        if (had == want) return
        val repo = EntryPointAccessors.fromApplication(context.applicationContext, ListsEntryPoint::class.java).addonRepository()
        runCatching {
            if (had != null) repo.removeAddon(had)
            if (want != null) repo.addAddon(want)
            p.edit().putString(KEY_ADDON, want).apply()
        }
    }

    // ---- 👍 / 👎 ------------------------------------------------------------------------------------------------------------------------

    /** This TV's vote on [id]: 1, -1 or 0. */
    suspend fun myVote(context: Context, id: String): Int {
        val res = request("$RATE_API?id=${URLEncoder.encode(id, "UTF-8")}&device=${deviceId(context)}") ?: return 0
        return res.optInt("mine", 0)
    }

    /** Sends 👍 (1), 👎 (-1) or takes the vote back (0). Returns the stored vote, or null on failure. */
    suspend fun vote(context: Context, target: Target, vote: Int): Int? {
        val res = request(RATE_API, JSONObject().put("id", target.id).put("type", target.type).put("vote", vote).put("device", deviceId(context)))
        return if (res?.optBoolean("ok", false) == true) res.optInt("mine", vote) else null
    }

    /** "series" for anything series-like, else "movie"; null for ids the site cannot rate (not IMDb / TMDB). */
    fun targetOf(id: String, apiType: String, name: String): Target? {
        val type = if (apiType.equals("series", true) || apiType.equals("tv", true) || apiType.equals("anime", true)) "series" else "movie"
        val clean = when {
            Regex("^tt\\d{3,10}$").matches(id) -> id
            Regex("^tmdb:\\d{1,9}$").matches(id) -> id
            else -> return null
        }
        return Target(clean, type, name)
    }
}

/**
 * The extra lines in the long-press poster menu: heEn("📋 הוסף לרשימה…", "📋 Add to list…") and 👍 / 👎. [onCloseMenu] closes the poster menu
 * (the list picker opens on its own, see [ShontiCommunityListsHost]).
 */
@Composable
fun ShontiPosterCommunityActions(id: String, apiType: String, name: String, onCloseMenu: () -> Unit) {
    val target = remember(id, apiType) { ShontiCommunityLists.targetOf(id, apiType, name) } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mine by remember(target.id) { mutableStateOf(0) }
    LaunchedEffect(target.id) { mine = ShontiCommunityLists.myVote(context, target.id) }

    Button(
        onClick = {
            ShontiCommunityLists.pickerTarget.value = target
            onCloseMenu()
        },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)
    ) { Text(heEn("📋 הוסף לרשימה…", "📋 Add to list…")) }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(1 to heEn("👍 אהבתי", "👍 Liked it"), -1 to heEn("👎 לא אהבתי", "👎 Didn't like it")).forEach { (v, label) ->
            Button(
                onClick = {
                    val next = if (mine == v) 0 else v
                    scope.launch { ShontiCommunityLists.vote(context, target, next)?.let { mine = it } }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.colors(
                    containerColor = if (mine == v) NuvioTheme.colors.FocusBackground.copy(alpha = 0.5f) else NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) { Text(if (mine == v) "✓ $label" else label) }
        }
    }
}

/** Place once near the root: shows the "add to list" picker when a poster asks for it. */
@Composable
fun ShontiCommunityListsHost() {
    val target by ShontiCommunityLists.pickerTarget.collectAsState()
    val t = target ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lists by remember(t) { mutableStateOf<List<ShontiCommunityLists.RemoteList>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var mode by remember(t) { mutableStateOf("pick") } // pick | new | join
    var text by remember(t) { mutableStateOf("") }
    var collaborative by remember(t) { mutableStateOf(false) }
    var message by remember(t) { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    val close = { ShontiCommunityLists.pickerTarget.value = null }
    val reload: suspend () -> Unit = { lists = ShontiCommunityLists.fetchKnown(context) }

    LaunchedEffect(t, mode) {
        if (mode == "pick") reload()
        runCatching { first.requestFocus() }
    }

    NuvioDialog(
        onDismiss = { if (mode == "pick") close() else mode = "pick" },
        title = when (mode) {
            "new" -> heEn("רשימה חדשה", "New list")
            "join" -> heEn("הצטרפות לרשימה", "Join a list")
            else -> heEn("הוסף לרשימה: ${t.name}", "Add to list: ${t.name}")
        },
        subtitle = when (mode) {
            "new" -> heEn("הרשימה תופיע כשורה בבית ובאתר shonti-nuvio.dev/lists", "The list shows as a row on Home and on shonti-nuvio.dev/lists")
            "join" -> heEn("מקלידים את הקוד מהאתר, למשל abcd2345-xy7k9p", "Type the code from the site, e.g. abcd2345-xy7k9p")
            else -> message ?: heEn("✓ = כבר ברשימה. לחיצה מוסיפה או מורידה.", "✓ = already in the list. Press to add or remove.")
        },
        width = 560.dp,
        usePlatformDefaultWidth = false,
    ) {
        when (mode) {
            "new" -> {
                LiveTvTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = heEn("שם הרשימה", "List name"),
                    keyboardType = KeyboardType.Text,
                    modifier = Modifier.fillMaxWidth().focusRequester(first),
                )
                LiveTvPillButton(
                    text = if (collaborative) heEn("✓ שיתופית (חברים מצטרפים עם קוד)", "✓ Shared (friends join with a code)") else heEn("רשימה רגילה (רק אני עורך)", "Regular list (only I edit)"),
                    onClick = { collaborative = !collaborative },
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    LiveTvPillButton(text = heEn("ביטול", "Cancel"), onClick = { mode = "pick" })
                    LiveTvPillButton(
                        text = if (busy == "new") heEn("יוצר…", "Creating…") else heEn("יצירה והוספה", "Create and add"),
                        enabled = text.isNotBlank() && busy == null,
                        onClick = {
                            busy = "new"
                            scope.launch {
                                val id = ShontiCommunityLists.create(context, text.trim(), collaborative)
                                if (id != null) ShontiCommunityLists.setInList(context, id, t, add = true)
                                message = if (id != null) heEn("נוצרה \"${text.trim()}\" ו-${t.name} נוסף אליה", "Created \"${text.trim()}\" and added ${t.name}") else heEn("לא הצלחתי ליצור את הרשימה", "Could not create the list")
                                busy = null
                                text = ""
                                mode = "pick"
                            }
                        },
                    )
                }
            }
            "join" -> {
                LiveTvTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = heEn("קוד הרשימה", "List code"),
                    keyboardType = KeyboardType.Text,
                    modifier = Modifier.fillMaxWidth().focusRequester(first),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    LiveTvPillButton(text = heEn("ביטול", "Cancel"), onClick = { mode = "pick" })
                    LiveTvPillButton(
                        text = if (busy == "join") heEn("בודק…", "Checking…") else heEn("הצטרפות", "Join"),
                        enabled = text.length >= 12 && busy == null,
                        onClick = {
                            busy = "join"
                            scope.launch {
                                val title = ShontiCommunityLists.join(context, text)
                                message = if (title != null) heEn("הצטרפת ל\"$title\"", "You joined \"$title\"") else heEn("הקוד לא נכון", "Wrong code")
                                busy = null
                                text = ""
                                mode = "pick"
                            }
                        },
                    )
                }
            }
            else -> {
                val known = ShontiCommunityLists.known(context)
                val loaded = lists
                if (loaded == null) {
                    Text(heEn("טוען…", "Loading…"), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("owner" to heEn("הרשימות שלי", "My lists"), "member" to heEn("רשימות שאני משתתף בהן", "Lists I'm in")).forEach { (role, header) ->
                        val mineOfRole = known.filter { it.role == role }
                        if (mineOfRole.isEmpty()) return@forEach
                        item(key = "h-$role") {
                            Text(header, style = MaterialTheme.typography.titleSmall, color = NuvioTheme.colors.TextSecondary)
                        }
                        items(mineOfRole, key = { it.id }) { k ->
                            val remote = loaded?.firstOrNull { it.id == k.id }
                            val inside = remote?.itemIds?.contains(t.id) == true
                            Button(
                                onClick = {
                                    if (busy != null || remote == null) return@Button
                                    busy = k.id
                                    scope.launch {
                                        val ok = ShontiCommunityLists.setInList(context, k.id, t, add = !inside)
                                        message = when {
                                            !ok -> heEn("לא נשמר, נסו שוב", "Not saved, try again")
                                            inside -> heEn("${t.name} הוסר מ\"${remote.title}\"", "${t.name} removed from \"${remote.title}\"")
                                            else -> heEn("${t.name} נוסף ל\"${remote.title}\"", "${t.name} added to \"${remote.title}\"")
                                        }
                                        reload()
                                        busy = null
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)
                            ) {
                                Text((if (inside) "✓  " else "") + (remote?.title ?: k.title) + if (busy == k.id) "  …" else "")
                            }
                        }
                    }
                }
                if (known.isEmpty()) {
                    Text(heEn("עוד אין לך רשימות. אפשר לפתוח אחת או להצטרף עם קוד.", "No lists yet. Start one or join with a code."), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiveTvPillButton(text = heEn("+ רשימה חדשה", "+ New list"), onClick = { mode = "new" }, modifier = Modifier.focusRequester(first))
                    LiveTvPillButton(text = heEn("הצטרפות עם קוד", "Join with a code"), onClick = { mode = "join" })
                    LiveTvPillButton(text = heEn("סגירה", "Close"), onClick = close)
                }
            }
        }
    }
}
