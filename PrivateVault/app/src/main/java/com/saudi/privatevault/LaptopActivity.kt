package com.saudi.privatevault

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SearchView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.saudi.privatevault.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The vault on the laptop, browsed from the phone. Videos stream straight
 * from the laptop; other files are fetched only while they are open, unless
 * "download to phone" keeps a copy in the phone's own vault.
 */
class LaptopActivity : BaseActivity() {

    // The plain list on a television; elsewhere the same screen as the tablet's own files.
    private lateinit var b: ActivityMainBinding
    private lateinit var adapter: VaultAdapter
    private var home: HomeScreen? = null

    private var laptopName = ""
    private var folders: List<Folder> = emptyList()
    private var items: List<VaultItem> = emptyList()
    private var sentFromPhone: Set<String> = emptySet()
    private var srcOf: Map<String, String> = emptyMap()
    private var deletedOnVault: Set<String> = emptySet()
    private var sending = false
    private var folderId: String? = null
    private var query = ""
    private var loaded = false
    private var loading = false
    private var searchMenuItem: MenuItem? = null
    private var linkDialog: AlertDialog? = null

    private val backInFolder = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (home?.back() == true) { render(); return }
            folderId = folders.firstOrNull { it.id == folderId }?.parentId
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folderId = savedInstanceState?.getString("folder")
        onBackPressedDispatcher.addCallback(this, backInFolder)
        laptopCache().deleteRecursively()
        if (!Tv.isTv(this)) {
            HomePictures.again()
            val h = HomeScreen(this, hooks, files); home = h
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = 0; window.navigationBarColor = 0
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = EfbUi.light; isAppearanceLightNavigationBars = EfbUi.light }
            setContentView(h.root)
            return
        }
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        setSupportActionBar(b.toolbar)
        b.toolbar.setNavigationIcon(R.drawable.ic_back)
        b.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        // One tap puts everything on the phone into the laptop's vault.
        b.fab.setText(R.string.send_phone_short)
        b.fab.setIconResource(R.drawable.ic_upload)
        b.fab.setOnClickListener { sendPhoneFiles() }

        adapter = VaultAdapter(::open, ::showMenu)
        adapter.videosIn = { id -> items.filter { it.folderId == id && it.kind == Kind.VIDEO } }
        b.list.layoutManager = LinearLayoutManager(this)
        b.list.adapter = adapter
        b.filters.setOnCheckedStateChangeListener { _, _ -> render() }
    }

    private val files = object : HomeFiles() {
        override val folders get() = this@LaptopActivity.folders
        override val items get() = this@LaptopActivity.items
        override fun subtree(id: String): Set<String?> = this@LaptopActivity.subtree(id)
        override fun pathOf(id: String?) = this@LaptopActivity.pathOf(id)
        // A video from here is kept by the player as "laptop:<id>"; one that came over from the phone by its id there.
        override fun key(id: String): String { val p = VaultLock.prefs(this@LaptopActivity); val k = "laptop:$id"
            return if (p.contains("pos_$k") || p.contains("done_$k") || p.contains("dur_$k") || p.contains("pdf_$k")) k else own(id)?.id ?: k }
        override fun picture(v: android.widget.ImageView, item: VaultItem, made: () -> Unit, none: () -> Unit) {
            val o = own(item.id); if (o != null) HomePictures.into(v, o, made, none) else HomePictures.intoFar(v, item, { LaptopClient.fileUrl(this@LaptopActivity, item.id) }, none)
        }
        override val away: String get() = if (!loaded) "" else getString(if (LaptopClient.isCloud(this@LaptopActivity)) R.string.vault_cloud else R.string.vault_laptop)
    }

    /** The phone's own copy of a file it sent there. */
    private fun own(id: String): VaultItem? = srcOf[id]?.takeIf { it.startsWith("phone:") }?.removePrefix("phone:")?.let { s -> VaultStore.items.firstOrNull { it.id == s } }

    private val hooks = object : HomeScreen.Hooks {
        override fun open(e: Entry) = this@LaptopActivity.open(e)
        override fun menu(e: Entry, anchor: View) = showMenu(e, anchor)
        override fun changed() = render()
        override fun add() = sendPhoneFiles()
        override fun lock() { VaultLock.unlocked = false; startActivity(Intent(this@LaptopActivity, LockActivity::class.java)) }
        override fun up() { folderId = folder(folderId)?.parentId; render() }
        override fun notes(f: Folder) { val ids = subtree(f.id); NotesActivity.cloud(this@LaptopActivity, f.name, f.id, items.filter { it.folderId in ids && it.kind == Kind.VIDEO }) }
        override fun go(to: Class<out android.app.Activity>) {
            // The tablet's own files are one instance, under this one.
            startActivity(Intent(this@LaptopActivity, to)); if (to == MainActivity::class.java) finish()
        }
        override fun sort() {
            val labels = arrayOf(getString(R.string.sort_newest), getString(R.string.sort_oldest), getString(R.string.sort_name), getString(R.string.sort_size))
            MaterialAlertDialogBuilder(this@LaptopActivity).setTitle(R.string.sort).setSingleChoiceItems(labels, VaultLock.prefs(this@LaptopActivity).getInt("sort_v2", SORT_DEFAULT)) { d, which ->
                VaultLock.prefs(this@LaptopActivity).edit().putInt("sort_v2", which).apply(); d.dismiss(); render() }.show()
        }
        override fun settings(anchor: View) {
            val p = PopupMenu(this@LaptopActivity, anchor); p.menuInflater.inflate(R.menu.laptop_menu, p.menu)
            for (id in intArrayOf(R.id.l_search, R.id.l_send_phone)) p.menu.findItem(id).isVisible = false
            p.setOnMenuItemClickListener { onOptionsItemSelected(it) }; p.show()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        home?.build()
    }

    /** Nothing to list: why. */
    private fun say(text: Int) {
        home?.let { it.show(null, emptyList(), text); it.linked(); return }
        b.empty.visibility = View.VISIBLE
        b.empty.setText(text)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("folder", folderId)
    }

    override fun onUnlockedResume() {
        if (!LaptopClient.isLinked(this)) {
            if (!loading) connectDialog()
        } else {
            // Pick up whatever was added on the laptop meanwhile.
            load()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            VaultStore.forgetViewOnly()
            laptopCache().deleteRecursively()
        }
    }

    private fun laptopCache() = File(cacheDir, "laptop")

    // ---- loading ----

    private fun load() {
        if (loading) return
        loading = true
        if (!loaded) {
            say(R.string.laptop_loading)
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    LaptopClient.index(this@LaptopActivity)
                } catch (e: Exception) {
                    e
                }
            }
            loading = false
            when (result) {
                is LaptopClient.Index -> {
                    laptopName = result.name
                    folders = result.folders
                    items = result.items
                    sentFromPhone = result.sources
                    srcOf = result.srcOf
                    deletedOnVault = result.deleted
                    // Deleted on the vault from another device: gone from this phone too.
                    val gone = VaultStore.items.filter { "phone:" + it.id in result.deleted }
                    for (g in gone) VaultStore.deleteItem(g)
                    loaded = true
                    supportActionBar?.subtitle = getString(if (LaptopClient.isCloud(this@LaptopActivity)) R.string.vault_cloud else R.string.vault_laptop)
                    home?.linked()
                    render()
                }
                is LaptopClient.NotAuthorized -> {
                    LaptopClient.unlink(this@LaptopActivity)
                    Toast.makeText(this@LaptopActivity, R.string.laptop_relink, Toast.LENGTH_LONG).show()
                    connectDialog()
                }
                else -> {
                    if (!loaded) {
                        say(R.string.laptop_offline)
                    } else {
                        Toast.makeText(this@LaptopActivity, R.string.laptop_offline_short, Toast.LENGTH_SHORT).show()
                    }
                    // No cloud signed in on this device yet: the files need the laptop on. Offer to link the cloud.
                    if (LaptopClient.known(this@LaptopActivity).none { it.startsWith("https") }) {
                        MaterialAlertDialogBuilder(this@LaptopActivity)
                            .setTitle(R.string.cloud_link_title)
                            .setMessage(R.string.cloud_link_msg)
                            .setPositiveButton(R.string.cloud_link_now) { _, _ -> connectDialog() }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    }
                }
            }
        }
    }

    private fun folder(id: String?) = folders.firstOrNull { it.id == id }

    private fun subtree(id: String): Set<String> {
        val out = mutableSetOf(id)
        var grew = true
        while (grew) {
            grew = false
            for (d in folders) if (d.parentId in out && out.add(d.id)) grew = true
        }
        return out
    }

    private fun pathOf(id: String?): String {
        val names = mutableListOf<String>()
        var cur = folder(id)
        while (cur != null) {
            names.add(0, cur.name)
            cur = folder(cur.parentId)
        }
        return names.joinToString(" / ")
    }

    private fun countIn(id: String): Int {
        val ids = subtree(id)
        return items.count { it.folderId in ids }
    }

    private fun sortItems(list: List<VaultItem>): List<VaultItem> =
        when (VaultLock.prefs(this).getInt("sort_v2", SORT_DEFAULT)) {
            1 -> list.sortedBy { it.added }
            2 -> list.sortedWith(compareBy(NaturalOrder) { it.name })
            3 -> list.sortedByDescending { it.size }
            else -> list.sortedByDescending { it.added }
        }

    /** Same rules as the phone's own vault screen. */
    private fun visibleItems(): Pair<List<Folder>, List<Pair<VaultItem, String?>>> {
        val filter = home?.filter ?: b.filters.checkedChipId
        fun passes(it: VaultItem) = when (filter) {
            R.id.chip_video -> it.playable
            R.id.chip_docs -> it.kind == Kind.PDF || it.kind == Kind.TEXT || it.kind == Kind.OTHER
            R.id.chip_images -> it.kind == Kind.IMAGE
            else -> true
        }
        val q = query.trim()
        return when {
            q.isNotEmpty() -> Pair(
                folders.filter { it.name.contains(q, ignoreCase = true) }.sortedWith(compareBy(NaturalOrder) { it.name }),
                sortItems(items.filter { it.name.contains(q, ignoreCase = true) && passes(it) })
                    .map { it to pathOf(it.folderId) },
            )
            filter != R.id.chip_all -> {
                val scope: Set<String?>? = folderId?.let { subtree(it) }
                Pair(
                    emptyList(),
                    sortItems(items.filter { (scope == null || it.folderId in scope) && passes(it) })
                        .map { it to if (it.folderId == folderId) null else pathOf(it.folderId) },
                )
            }
            else -> Pair(
                folders.filter { it.parentId == folderId }.sortedWith(compareBy(NaturalOrder) { it.name }),
                sortItems(items.filter { it.folderId == folderId }).map { it to null },
            )
        }
    }

    private fun render() {
        home?.let { query = it.query }
        // Not read yet: what is to be shown is said by the reading of it.
        if (home != null && !loaded) return
        if (folderId != null && folder(folderId) == null) folderId = null
        val (fs, its) = visibleItems()
        val searching = query.isNotBlank()
        val list = mutableListOf<Entry>()
        fs.forEach { list.add(Entry.FolderEntry(it, countIn(it.id), if (searching) pathOf(it.parentId) else null)) }
        its.forEach { (item, path) -> list.add(Entry.FileEntry(item, path)) }
        home?.let {
            it.show(folder(folderId), list, R.string.laptop_empty)
            backInFolder.isEnabled = folderId != null || it.deeper
            return
        }
        adapter.submit(list)
        b.empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        b.empty.setText(if (searching) R.string.empty_search else R.string.laptop_empty)

        val inFolder = folderId != null
        backInFolder.isEnabled = inFolder
        supportActionBar?.title = if (inFolder) folder(folderId)?.name else getString(R.string.laptop)
        supportActionBar?.subtitle = if (inFolder) pathOf(folderId) else laptopName.ifEmpty { null }
    }

    // ---- opening ----

    private fun open(e: Entry) {
        when (e) {
            is Entry.FolderEntry -> {
                folderId = e.folder.id
                if (query.isNotBlank()) {
                    query = ""
                    home?.clearSearch()
                    searchMenuItem?.collapseActionView()
                }
                home?.showAll() ?: b.filters.check(R.id.chip_all)
                render()
            }
            is Entry.FileEntry -> openItem(e.item)
        }
    }

    private fun openItem(item: VaultItem) {
        if (item.playable) {
            // The folder's videos play one after another, streamed from the laptop.
            val queue = sortItems(items.filter { it.folderId == item.folderId && it.playable })
            startActivity(
                Intent(this, VideoPlayerActivity::class.java)
                    .putExtra(Viewers.EXTRA_ID, "laptop:" + item.id)
                    .putExtra(VideoPlayerActivity.EXTRA_IDS, queue.map { "laptop:" + it.id }.toTypedArray())
                    .putExtra(VideoPlayerActivity.EXTRA_NAMES, queue.map { it.name }.toTypedArray())
                    .putExtra(VideoPlayerActivity.EXTRA_URLS, queue.map { LaptopClient.fileUrl(this, it.id) }.toTypedArray())
            )
            return
        }
        val dir = laptopCache().apply { mkdirs() }
        if (LaptopClient.isOffice(item.name) && !item.name.startsWith("~")) {
            // Word, PowerPoint, Excel: read as PDF, with the pen and the contents.
            val pdf = File(dir, item.id + ".pdf")
            fetch(item, pdf, asPdf = true, onNoConverter = { openOther(item, dir) }) {
                val local = VaultItem("laptop:" + item.id, item.name, pdf.absolutePath, "application/pdf", pdf.length(), item.added, null)
                VaultStore.viewOnly(local)
                startActivity(Intent(this, PdfViewerActivity::class.java).putExtra(Viewers.EXTRA_ID, local.id))
            }
            return
        }
        openOther(item, dir)
    }

    private fun openOther(item: VaultItem, dir: File) {
        val ext = item.name.substringAfterLast('.', "").lowercase()
        val target = File(dir, item.id + if (ext.isNotEmpty() && ext.length <= 6) ".$ext" else "")
        fetch(item, target) {
            val local = VaultItem("laptop:" + item.id, item.name, target.absolutePath, item.mime, item.size, item.added, null)
            VaultStore.viewOnly(local)
            val cls = when (item.kind) {
                Kind.PDF -> PdfViewerActivity::class.java
                Kind.TEXT -> TextViewerActivity::class.java
                Kind.IMAGE -> ImageViewerActivity::class.java
                else -> null
            }
            if (cls == null) Viewers.openWith(this, local)
            else startActivity(Intent(this, cls).putExtra(Viewers.EXTRA_ID, local.id))
        }
    }

    /** Downloads with a progress dialog, then runs [done] on the main thread. */
    private fun fetch(
        item: VaultItem,
        target: File,
        asPdf: Boolean = false,
        onNoConverter: (() -> Unit)? = null,
        done: () -> Unit,
    ) {
        if (target.exists() && (asPdf || target.length() == item.size)) {
            done()
            return
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(item.name)
            .setMessage(getString(if (asPdf) R.string.converting else R.string.downloading, 0))
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            // 0 done, 1 failed, 2 this vault cannot make a PDF.
            val result = withContext(Dispatchers.IO) {
                try {
                    LaptopClient.download(this@LaptopActivity, item.id, target, asPdf) { pct ->
                        runOnUiThread { dialog.setMessage(getString(R.string.downloading, pct)) }
                    }
                    0
                } catch (e: LaptopClient.NoConverter) {
                    2
                } catch (e: IOException) {
                    1
                }
            }
            dialog.dismiss()
            when {
                result == 0 -> done()
                result == 2 && onNoConverter != null -> {
                    Toast.makeText(this@LaptopActivity, R.string.no_converter, Toast.LENGTH_LONG).show()
                    onNoConverter()
                }
                else -> Toast.makeText(this@LaptopActivity, R.string.download_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showMenu(e: Entry, anchor: View) {
        val popup = PopupMenu(this, anchor)
        if (e is Entry.FileEntry) popup.menu.add(0, 1, 0, R.string.download_to_phone)
        val videos = when (e) { is Entry.FileEntry -> listOf(e.item); is Entry.FolderEntry -> subtree(e.folder.id).let { ids -> items.filter { it.folderId in ids } } }.filter { it.kind == Kind.VIDEO }
        if (videos.isNotEmpty()) popup.menu.add(0, 3, 0, if (e is Entry.FileEntry) R.string.notes_pdf else R.string.notes_pdf_folder)
        popup.menu.add(0, 2, 1, R.string.cloud_delete)
        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> (e as? Entry.FileEntry)?.let { f -> downloadToPhone(f.item) }
                2 -> confirmDelete(e)
                3 -> if (e is Entry.FolderEntry) NotesActivity.cloud(this, e.folder.name, e.folder.id, videos) else NotesActivity.one(this, NotesActivity.cloudJob(videos[0]))
            }
            true
        }
        popup.show()
    }

    /** Deleted on the vault, so from every device that syncs with it; asked first. */
    private fun confirmDelete(e: Entry) {
        val (kind, id, name) = when (e) {
            is Entry.FileEntry -> Triple("item", e.item.id, e.item.name)
            is Entry.FolderEntry -> Triple("folder", e.folder.id, e.folder.name)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.cloud_delete_q, name))
            .setMessage(if (kind == "folder") R.string.cloud_delete_folder_msg else R.string.cloud_delete_msg)
            .setPositiveButton(R.string.cloud_delete) { _, _ ->
                lifecycleScope.launch {
                    val err = withContext(Dispatchers.IO) {
                        try { LaptopClient.delete(this@LaptopActivity, kind, id); null } catch (x: Exception) { x }
                    }
                    if (err == null) {
                        // This phone's own copy goes too, when the file came from it.
                        if (kind == "item") srcOf[id]?.takeIf { it.startsWith("phone:") }?.let { s ->
                            VaultStore.items.firstOrNull { it.id == s.removePrefix("phone:") }?.let { VaultStore.deleteItem(it) }
                        }
                        Toast.makeText(this@LaptopActivity, R.string.cloud_deleted, Toast.LENGTH_SHORT).show()
                        load()
                    } else Toast.makeText(this@LaptopActivity, getString(R.string.cloud_delete_failed, err.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadToPhone(item: VaultItem) {
        val target = VaultStore.downloadTarget(item.name)
        fetch(item, target) {
            lifecycleScope.launch {
                val kept = VaultStore.adopt(target, item.name, item.mime, null)
                withContext(Dispatchers.IO) { VaultStore.makeThumb(kept) }
                Toast.makeText(this@LaptopActivity, R.string.downloaded_to_phone, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---- sending the phone's vault to the laptop ----

    /** The phone file's place on the laptop: the "phone" folder, then its folders on the phone. */
    private fun laptopPath(item: VaultItem): String {
        val names = mutableListOf(item.name.replace('/', '-'))
        var cur = VaultStore.folder(item.folderId)
        while (cur != null) {
            names.add(0, cur.name.replace('/', '-'))
            cur = VaultStore.folder(cur.parentId)
        }
        names.add(0, getString(R.string.send_phone_folder))
        return names.joinToString("/")
    }

    private fun sendPhoneFiles() {
        if (sending || !loaded) return
        val pending = VaultStore.items.filter { !it.isLink && "phone:" + it.id !in sentFromPhone && "phone:" + it.id !in deletedOnVault }
        if (pending.isEmpty()) {
            Toast.makeText(this, R.string.send_phone_none, Toast.LENGTH_LONG).show()
            return
        }
        val total = pending.sumOf { it.size }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.send_phone)
            .setMessage(getString(R.string.send_phone_confirm, pending.size, android.text.format.Formatter.formatFileSize(this, total)))
            .setPositiveButton(R.string.send_phone_go) { _, _ -> runSend(pending) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun runSend(pending: List<VaultItem>) {
        sending = true
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.send_phone)
            .setMessage(getString(R.string.send_phone_progress, 1, pending.size, 0))
            .setCancelable(false)
            .show()
        // The screen stays on so a long send is not cut by the phone sleeping.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            var failed = 0
            for ((i, item) in pending.withIndex()) {
                val ok = withContext(Dispatchers.IO) {
                    var small: java.io.File? = null
                    try {
                        // A video goes up at 720p: made on the phone first, the copy deleted after.
                        if (item.kind == Kind.VIDEO) {
                            runOnUiThread { dialog.setMessage(getString(R.string.send_compressing, i + 1, pending.size)) }
                            small = try { Compress.to720(this@LaptopActivity, VaultStore.fileOf(item)) } catch (e: Exception) { null }
                        }
                        val f = small ?: VaultStore.fileOf(item)
                        val size = f.length().coerceAtLeast(1)
                        var last = -1
                        LaptopClient.upload(this@LaptopActivity, f, laptopPath(item), "phone:" + item.id) { done ->
                            val pct = (done * 100 / size).toInt()
                            if (pct != last) {
                                last = pct
                                runOnUiThread { dialog.setMessage(getString(R.string.send_phone_progress, i + 1, pending.size, pct)) }
                            }
                        }
                        true
                    } catch (e: IOException) {
                        false
                    } finally {
                        small?.delete()
                    }
                }
                if (!ok) failed++
            }
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            dialog.dismiss()
            sending = false
            val sent = pending.size - failed
            Toast.makeText(
                this@LaptopActivity,
                if (failed == 0) getString(R.string.send_phone_done, sent) else getString(R.string.send_phone_partial, sent, failed),
                Toast.LENGTH_LONG,
            ).show()
            load()
        }
    }

    // ---- linking ----

    private fun connectDialog() {
        if (linkDialog?.isShowing == true) return
        val pad = (resources.displayMetrics.density * 20).toInt()
        val address = EditText(this).apply {
            setSingleLine()
            hint = getString(R.string.laptop_address)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(LaptopClient.url(this@LaptopActivity)?.removePrefix("http://") ?: "")
        }
        val password = EditText(this).apply {
            setSingleLine()
            hint = getString(R.string.laptop_password)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(address)
            addView(password)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.laptop_link_title)
            .setMessage(R.string.laptop_link_help)
            .setView(box)
            .setPositiveButton(R.string.laptop_connect, null)
            .setNeutralButton(R.string.laptop_find, null)
            .setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .setCancelable(false)
            .show()
        linkDialog = dialog
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { find(address) }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw = address.text.toString().trim()
            if (raw.isEmpty()) {
                address.error = getString(R.string.laptop_address)
                return@setOnClickListener
            }
            val url = LaptopClient.normalize(raw)
            val pw = password.text.toString()
            loading = true
            lifecycleScope.launch {
                val r = withContext(Dispatchers.IO) { LaptopClient.login(this@LaptopActivity, url, pw) }
                loading = false
                when (r) {
                    LaptopClient.LoginResult.Ok -> {
                        dialog.dismiss()
                        load()
                    }
                    LaptopClient.LoginResult.Wrong -> password.error = getString(R.string.lock_wrong)
                    is LaptopClient.LoginResult.Wait -> password.error = getString(R.string.lock_wait, r.seconds)
                    LaptopClient.LoginResult.Unreachable -> address.error = getString(R.string.laptop_unreachable)
                }
            }
        }
        if (address.text.isEmpty()) find(address)
    }

    private fun find(address: EditText) {
        Toast.makeText(this, R.string.laptop_searching, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                try {
                    LaptopClient.discover()
                } catch (e: Exception) {
                    emptyList()
                }
            }
            if (found.isEmpty()) {
                Toast.makeText(this@LaptopActivity, R.string.laptop_not_found, Toast.LENGTH_LONG).show()
            } else {
                address.setText(found[0].url.removePrefix("http://"))
                address.error = null
            }
        }
    }

    // ---- menu ----

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.laptop_menu, menu)
        searchMenuItem = menu.findItem(R.id.l_search)
        val sv = searchMenuItem?.actionView as SearchView
        sv.queryHint = getString(R.string.search)
        sv.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(q: String?) = true
            override fun onQueryTextChange(q: String?): Boolean {
                query = q ?: ""
                render()
                return true
            }
        })
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.l_refresh -> load()
            R.id.l_send_phone -> sendPhoneFiles()
            R.id.l_ai_key -> AiKey.ask(this)
            R.id.l_unlink -> {
                LaptopClient.unlink(this)
                folders = emptyList()
                items = emptyList()
                loaded = false
                if (home != null) say(R.string.laptop_empty) else render()
                connectDialog()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }
}
