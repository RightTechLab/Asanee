package com.asanee.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.asanee.ffi.Account
import com.asanee.ffi.AsaneeException
import com.asanee.ffi.AsaneeInterface
import com.asanee.ffi.Backend
import com.asanee.ffi.HistoryFilter
import com.asanee.ffi.LoginStep
import com.asanee.ffi.PayOutcome
import com.asanee.ffi.PayeeKind
import com.asanee.ffi.PocketDraft
import com.asanee.ffi.Prefs
import com.asanee.ffi.Tx
import com.asanee.ffi.TxKind
import com.asanee.ffi.looseId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.asanee.ffi.Pocket as CorePocket

val LOOSE: String by lazy { looseId() }

/** What a dead connection or an expired session can stop. */
enum class Need { Send, Receive, Move, Edit, CreateOrDelete }

/** A message at the bottom. A new object each time, so the same words twice show twice. */
class Toast(val text: String)

/**
 * Everything on screen, and every action. Lives as long as the process, not a screen: work started here finishes and
 * is recorded wherever the user has gone since.
 */
class AppState(
    private val core: AsaneeInterface,
    val platform: Platform,
    private val scope: CoroutineScope = MainScope(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    val now: () -> Long = ::nowSeconds,
) {
    var snapshot by mutableStateOf(core.snapshot())
        private set
    var accounts by mutableStateOf(core.accounts())
        private set
    var prefs by mutableStateOf(core.prefs())
        private set
    /** An estimate, and null when there is none to trust. */
    var thbPerBtc by mutableStateOf<Double?>(null)
        private set
    private var rateAt = 0L

    var stack by mutableStateOf(listOf(if (snapshot == null) Screen.Start() else Screen.Home))
        private set
    val top get() = stack.last()
    var sheet by mutableStateOf<Sheet?>(null)
    var toast by mutableStateOf<Toast?>(null)

    var hidden by mutableStateOf(prefs.hideOnOpen)
    var locked by mutableStateOf(prefs.lockOnOpen && snapshot != null)
        private set
    /** The last check found no biometric and no passcode on this device. */
    var noDeviceLock by mutableStateOf(false)
        private set
    /** The phone's settings forbid notices, so only a visit there can turn them on. */
    var noticesRefused by mutableStateOf(false)
        private set
    private var authenticating = false
    private var leftWhileAsked = false

    var offline by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    /** One change at a time: every button that starts one is off while it runs. */
    var work by mutableStateOf<Work?>(null)
        private set
    val busy get() = work != null
    /** A payment is on its way, whatever screen is showing. */
    var paying by mutableStateOf(false)
        private set

    private val reloading = Mutex()
    /** The login under way. The core keeps its password until the login is through or cancelled. */
    private var loginTicket: String? = null

    init {
        speak(prefs.language)
    }

    val money get() = Money(thbPerBtc, prefs.bahtFirst, hidden)
    val account: Account? get() = snapshot?.account
    val expired get() = snapshot?.sessionExpired == true
    val hasAddresses get() = snapshot?.addressDomain != null

    private suspend fun <T> ask(block: () -> T): Result<T> = withContext(io) { runCatching(block) }

    fun say(text: String) {
        toast = Toast(text)
    }

    // Pockets

    private fun loosePocket(balance: Long, name: String) = CorePocket(LOOSE, name, balance, 0, "tray", NO_COLOR, null)

    /** The pocket behind an id, or the loose money dressed as one. */
    fun pocket(id: String): CorePocket = when (id) {
        LOOSE -> loosePocket(snapshot?.loose ?: 0, t("ยังไม่จัดกระเป๋า", "Unsorted"))
        else -> snapshot?.pockets?.find { it.id == id } ?: loosePocket(0, t("กระเป๋าที่ลบแล้ว", "Deleted pocket")).copy(id = id)
    }

    /** How a pocket is called inside a sentence. */
    fun nameOf(id: String) = if (id == LOOSE) t("เงินที่ยังไม่จัด", "Unsorted") else pocket(id).name

    private fun firstPocket() = snapshot?.pockets?.firstOrNull()?.id ?: LOOSE

    // Moving between screens

    fun push(screen: Screen) {
        sheet = null
        stack = stack + screen
    }

    private fun replaceTop(screen: Screen) {
        stack = stack.dropLast(1) + screen
    }

    /** Changes the top screen's own data, if it is still that kind of screen. */
    internal inline fun <reified T : Screen> edit(change: (T) -> T) {
        val screen = top
        if (screen is T) setTop(change(screen))
    }

    @PublishedApi
    internal fun setTop(screen: Screen) = replaceTop(screen)

    val canGoBack get() = sheet != null || stack.size > 1 || top == Screen.Connected

    fun back() {
        val screen = top
        when {
            sheet != null -> sheet = null
            screen is Screen.Edit && screen.dressing -> replaceTop(screen.copy(dressing = false))
            screen is Screen.Connected || screen is Screen.Paying || screen is Screen.PayResult || screen is Screen.Received -> home()
            stack.size > 1 -> {
                stack = stack.dropLast(1)
                // Money may have come in while the address was on screen, and nothing else would say so.
                if (screen is Screen.Receive || screen is Screen.Invoice) refresh()
                // Only these two can still go on with it.
                if (stack.none { it is Screen.Code || it is Screen.Import }) loginTicket?.let(::cancelLogin)
            }
        }
    }

    fun home() {
        sheet = null
        stack = listOf(Screen.Home)
    }

    /** Says why `need` cannot happen now, or returns false when it can. */
    fun blocked(need: Need): Boolean {
        val stopped = expired && when (account?.backend) {
            Backend.NWC -> need == Need.Send || need == Need.Receive
            else -> need == Need.CreateOrDelete
        }
        when {
            offline -> say(t("ออฟไลน์อยู่ ใช้ได้เมื่อต่อเน็ตแล้ว", "You're offline. This works once you're connected."))
            stopped -> say(t("การเชื่อมต่อหมดอายุ เข้าสู่ระบบใหม่ก่อน", "Your connection expired. Log in again first."))
            else -> return false
        }
        return true
    }

    // Loading

    /** The one way the snapshot changes. In order, so an older read never lands on a newer one. */
    private suspend fun reload() = reloading.withLock {
        ask { core.snapshot() to core.accounts() }
            .onSuccess { snapshot = it.first; accounts = it.second }
            .onFailure { say(errorText(it)) }
    }

    fun refresh() {
        if (refreshing || snapshot == null) return
        refreshing = true
        scope.launch {
            do {
                val asked = account?.id
                val result = ask { core.refresh() }
                reload()
                val same = account?.id == asked
                if (same) {
                    val error = result.exceptionOrNull()
                    offline = error is AsaneeException.Unreachable
                    if (error != null && !offline && error !is AsaneeException.SessionExpired) say(errorText(error))
                    // Seen here, it is no news to the background look any more, so this is the place to tell.
                    result.getOrNull()?.takeIf { it.isNotEmpty() }?.let { wording(it, hidden) }?.let { say("${it.title} · ${it.text}") }
                }
            } while (!same && account != null)
            refreshing = false
        }
        scope.launch {
            ask { core.btcThb() }
                .onSuccess { setRate(it.takeIf { r -> r > 0 }); rateAt = now() }
                .onFailure { if (now() - rateAt > RATE_KEEPS) setRate(null) }
        }
    }

    /** A rate that comes or goes can change the unit on screen, as the user's own switch does. */
    private fun setRate(rate: Double?) {
        val before = money.baht
        thbPerBtc = rate
        if (money.baht != before) forgetTyped()
    }

    fun onForeground() = refresh()

    fun onBackground() {
        // The system's own passcode page can cover the app. Only the answer tells that from leaving.
        if (authenticating) leftWhileAsked = true else guard()
    }

    private fun guard() {
        if (snapshot == null) return
        if (prefs.lockOnOpen) locked = true
        if (prefs.hideOnOpen) hidden = true
    }

    // Locking

    private suspend fun authenticate(reason: String): Auth {
        if (authenticating) return Auth.Refused
        authenticating = true
        leftWhileAsked = false
        var answer = Auth.Refused
        try {
            answer = platform.authenticate(reason)
        } finally {
            authenticating = false
            noDeviceLock = answer == Auth.NotSetUp
            if (leftWhileAsked && answer != Auth.Passed) guard()
        }
        return answer
    }

    fun unlock() {
        scope.launch { if (authenticate(t("เปิดอัสนี", "Open Asanee")) == Auth.Passed) locked = false }
    }

    /** Only offered where nothing on the device could open the lock. Asks again, as a passcode may have been set since. */
    fun openWithoutLock() {
        scope.launch {
            when (authenticate(t("เปิดอัสนี", "Open Asanee"))) {
                Auth.Passed -> locked = false
                Auth.Refused -> Unit
                Auth.NotSetUp -> { savePrefs(prefs.copy(lockOnOpen = false)); locked = false }
            }
        }
    }

    fun payWithoutAsking() {
        scope.launch {
            if (authenticate(t("เลิกถามก่อนจ่าย", "Stop asking before paying")) == Auth.Refused) return@launch
            savePrefs(prefs.copy(askBeforePay = false))
            sheet = null
        }
    }

    /** Turning a guard off needs the guard first, or whoever holds the open phone could do it. */
    fun changePrefs(new: Prefs) {
        val weaker = (prefs.lockOnOpen && !new.lockOnOpen) || (prefs.askBeforePay && !new.askBeforePay)
        if (!weaker) return savePrefs(new)
        scope.launch { if (authenticate(t("เปลี่ยนการตั้งค่าความปลอดภัย", "Change security settings")) != Auth.Refused) savePrefs(new) }
    }

    private fun savePrefs(new: Prefs) {
        val old = prefs
        prefs = new
        scope.launch { ask { core.setPrefs(new) }.onFailure { prefs = old; say(errorText(it)) } }
    }

    fun setNotify(on: Boolean) {
        scope.launch {
            noticesRefused = on && !platform.allowNotices()
            if (!noticesRefused) savePrefs(prefs.copy(notify = on))
        }
    }

    fun swapUnit() {
        if (!money.hasBaht) return
        setBahtFirst(!prefs.bahtFirst)
    }

    /** What was typed was typed in the old unit, so it goes. */
    fun setBahtFirst(baht: Boolean) {
        savePrefs(prefs.copy(bahtFirst = baht))
        forgetTyped()
    }

    private fun forgetTyped() {
        stack = stack.map {
            when (it) {
                is Screen.Move -> it.copy(amount = Amount())
                is Screen.Receive -> it.copy(amount = Amount())
                is Screen.PayAmount -> it.copy(amount = Amount())
                else -> it
            }
        }
    }

    // Connecting

    /**
     * Shows the waiting screen over the form while `work` runs. Then the form is on top again for `done` or `failed`,
     * which returns false to leave the error to the failure screen. `late` gets an answer that came after the user left.
     */
    private fun <T> connect(
        service: Backend,
        host: String,
        work: () -> T,
        failed: (Throwable) -> Boolean = { false },
        late: (T) -> Unit = {},
        done: suspend (T) -> Unit,
    ) {
        val wait = Screen.Connecting(service)
        push(wait)
        val using = account
        scope.launch {
            val result = ask(work)
            if (top !== wait) {
                result.onSuccess(late)
                reload()
                // Cancelled too late: the first account exists, so there is a home to show.
                if (snapshot != null && stack.first() is Screen.Start) return@launch connected()
                // The core makes a new account the active one, and the next payment must not leave from it unseen.
                val added = result.getOrNull() as? Account
                if (using != null && added != null && account?.id == added.id) {
                    ask { core.activate(using.id) }
                    reload()
                    say(t("เพิ่ม${added.name}ก่อนยกเลิกทัน ตอนนี้ยังใช้${account?.name}อยู่", "${added.name} was added before you cancelled. You're still using ${account?.name}."))
                }
                return@launch
            }
            stack = stack.dropLast(1)
            result.onSuccess { done(it) }.onFailure { if (!failed(it)) push(connectFailure(it, service, host)) }
        }
    }

    private fun connectFailure(error: Throwable, service: Backend, host: String) = when {
        error is AsaneeException.Unreachable && service == Backend.LNBITS -> Screen.ConnectFailed(
            t("ติดต่อเซิร์ฟเวอร์ไม่ได้", "Can't reach the server"),
            t("$host ไม่ตอบ เงินของคุณยังอยู่ที่เดิม", "$host isn't answering. Your money is still where it was."),
            listOf(t("ที่อยู่เซิร์ฟเวอร์ถูกต้องหรือเปล่า", "Is the server address right?"), t("มือถือต่อเน็ตอยู่หรือเปล่า", "Is your phone online?"), t("ถ้าเป็นเซิร์ฟเวอร์ของคุณ เครื่องเปิดอยู่หรือเปล่า", "If it's your own server, is it running?")),
        )
        error is AsaneeException.BadConnectionLink ->
            Screen.ConnectFailed(t("เชื่อมไม่สำเร็จ", "Couldn't connect"), t("ลิงก์ NWC นี้ใช้ไม่ได้ ลองคัดลอกใหม่ทั้งบรรทัด หรือสร้างลิงก์ใหม่ในกระเป๋าเดิม", "This NWC link doesn't work. Copy the whole line again, or make a new link in your other wallet."))
        error is AsaneeException.Unreachable ->
            Screen.ConnectFailed(t("เชื่อมไม่สำเร็จ", "Couldn't connect"), t("${error.host} ไม่ตอบ ดูว่ามือถือต่อเน็ตอยู่ แล้วลองอีกครั้ง", "${error.host} isn't answering. Check that your phone is online and try again."))
        else -> Screen.ConnectFailed(t("เชื่อมไม่สำเร็จ", "Couldn't connect"), errorText(error))
    }

    fun checkServer() {
        val form = top as? Screen.Server ?: return
        val typed = form.address.trim().trimEnd('/')
        serverProblem(typed)?.let { return replaceTop(form.copy(problem = it)) }
        connect(Backend.LNBITS, bareHost(typed), { core.checkServer(typed) }) { push(Screen.Login(it)) }
    }

    private fun cancelLogin(ticket: String) {
        if (loginTicket == ticket) loginTicket = null
        scope.launch { ask { core.cancelLogin(ticket) } }
    }

    private val LoginStep.ticketId get() = when (this) {
        is LoginStep.NeedsCode -> ticket
        is LoginStep.Ready -> ticket
    }

    fun login() {
        val form = top as? Screen.Login ?: return
        if (form.username.isBlank() || form.password.isEmpty()) return
        connect(
            Backend.LNBITS, bareHost(form.server),
            work = { core.login(form.server, form.username.trim(), form.password) },
            failed = { error ->
                val used = form.copy(password = "", problem = null)
                when (error) {
                    is AsaneeException.WrongPassword -> replaceTop(used.copy(problem = LoginProblem.WrongPassword))
                    is AsaneeException.TwoFactorNotSetUp -> { replaceTop(used); push(Screen.TwoFactorMissing(form.server)) }
                    else -> return@connect false
                }
                true
            },
            late = { cancelLogin(it.ticketId) },
        ) { step ->
            loginTicket = step.ticketId
            replaceTop(form.copy(password = "", problem = null))
            when (step) {
                is LoginStep.NeedsCode -> push(Screen.Code(form.server, form.renews, step.ticket))
                is LoginStep.Ready -> signedIn(form.server, form.renews, step.ticket)
            }
        }
    }

    fun submitCode() {
        val form = top as? Screen.Code ?: return
        if (form.code.length < 6) return
        connect(
            Backend.LNBITS, bareHost(form.server),
            work = { core.submitCode(form.ticket, form.code) },
            failed = { error ->
                when (error) {
                    is AsaneeException.WrongCode -> replaceTop(form.copy(code = "", wrong = true))
                    is AsaneeException.CodeExpired -> {
                        stack = stack.dropLast(1)
                        edit<Screen.Login> { it.copy(problem = LoginProblem.CodeExpired) }
                    }
                    else -> return@connect false
                }
                true
            },
        ) { signedIn(form.server, form.renews, form.ticket) }
    }

    fun useToken() {
        val form = top as? Screen.Token ?: return
        if (form.token.isBlank()) return
        connect(
            Backend.LNBITS, bareHost(form.server),
            work = { core.useToken(form.server, form.token.trim()) },
            failed = { error ->
                (error is AsaneeException.TokenRefused).also { if (it) replaceTop(form.copy(refused = true)) }
            },
            late = ::cancelLogin,
        ) {
            loginTicket = it
            signedIn(form.server, form.renews, it)
        }
    }

    private fun signedIn(server: String, renews: String?, ticket: String) {
        val host = bareHost(server)
        if (renews != null) connect(Backend.LNBITS, host, { core.renewSession(renews, ticket) }) { renewed() }
        else connect(Backend.LNBITS, host, { core.importPreview(ticket) }) { push(Screen.Import(ticket, it)) }
    }

    private suspend fun renewed() {
        loginTicket = null
        reload()
        home()
        refresh()
    }

    fun finishImport() {
        val form = top as? Screen.Import ?: return
        val chosen = form.preview.others.map { it.id } - form.skipped
        connect(Backend.LNBITS, "LNbits", { core.finishImport(form.ticket, chosen) }) { connected() }
    }

    fun connectNwc(link: String) {
        val form = top as? Screen.Nwc ?: return
        if (link.isBlank()) return
        replaceTop(form.copy(link = link))
        val renews = form.renews
        if (renews != null) connect(Backend.NWC, "", { core.renewNwc(renews, link.trim()) }) { platform.clearPasted(); renewed() }
        else connect(Backend.NWC, "", { core.connectNwc(link.trim()) }) { platform.clearPasted(); connected() }
    }

    private suspend fun connected() {
        loginTicket = null
        reload()
        stack = listOf(Screen.Connected)
        refresh()
    }

    fun reconnect() {
        val account = account ?: return
        push(if (account.backend == Backend.LNBITS) Screen.Login(account.host, account.id) else Screen.Nwc(account.id))
    }

    // Accounts

    fun switchTo(account: Account) = change(Work.SwitchAccount) {
        ask { core.activate(account.id) }.onFailure { return@change say(errorText(it)) }
        reload()
        offline = false
        home()
        say(t("สลับเป็น${account.name}แล้ว", "Switched to ${account.name}"))
        refresh()
    }

    fun disconnect() = change(Work.Disconnect) {
        val leaving = account ?: return@change
        ask { core.disconnect(leaving.id) }.onFailure { return@change say(errorText(it)) }
        reload()
        val next = accounts.firstOrNull()
        if (snapshot == null && next != null) {
            ask { core.activate(next.id) }
            reload()
        }
        offline = false
        sheet = null
        stack = listOf(if (snapshot == null) Screen.Start() else Screen.Home)
        refresh()
    }

    private fun change(kind: Work, run: suspend () -> Unit) {
        if (busy) return
        work = kind
        scope.launch { try { run() } finally { work = null } }
    }

    // Pockets: create, edit, delete, move

    fun openPocket(id: String) = push(Screen.Pocket(id))

    /** The newest payments of a pocket. The core gives one month at a time, so this walks back until there are enough. */
    suspend fun loadPocketTxs() {
        val id = (top as? Screen.Pocket)?.id ?: return
        val today = BangkokTime(now())
        var month = today.year * 12 + today.month - 1
        val found = mutableListOf<Tx>()
        do {
            val filter = HistoryFilter(month / 12, (month % 12 + 1).toUInt(), id, null)
            val page = ask { core.history(filter) }.getOrElse { return say(errorText(it)) }
            found += page.txs
            month--
        } while (page.hasOlder && found.size < POCKET_TXS)
        edit<Screen.Pocket> { if (it.id == id) it.copy(txs = found) else it }
    }

    fun openCreate() {
        if (!blocked(Need.CreateOrDelete)) push(Screen.Edit(id = null, color = (snapshot?.pockets?.size ?: 0) % POCKET_COLORS.size))
    }

    fun openEdit(id: String) {
        val p = pocket(id)
        val name = p.address?.substringBefore('@').orEmpty()
        push(
            Screen.Edit(
                id, p.name, p.icon, p.color.toInt(), if (p.goal > 0) p.goal.toString() else "",
                address = name, savedAddress = name, check = if (name.isEmpty()) NameCheck.None else NameCheck.Free,
            ),
        )
    }

    fun typeAddress(typed: String) = edit<Screen.Edit> {
        val name = typed.lowercase().filterNot(Char::isWhitespace)
        val check = when {
            name.isEmpty() -> NameCheck.None
            name == it.savedAddress -> NameCheck.Free
            !ADDRESS_NAME.matches(name) -> NameCheck.Invalid
            else -> NameCheck.Busy
        }
        it.copy(address = name, check = check)
    }

    suspend fun checkAddress(name: String) {
        val answer = ask { core.checkAddressName(name) }.fold(NameCheck::of) { NameCheck.Unknown }
        edit<Screen.Edit> { if (it.address == name && it.check == NameCheck.Busy) it.copy(check = answer) else it }
    }

    fun savePocket() {
        val form = top as? Screen.Edit ?: return
        if (!form.valid || blocked(if (form.id == null) Need.CreateOrDelete else Need.Edit)) return
        val draft = PocketDraft(
            form.name.trim(), form.goal.toLongOrNull() ?: 0, form.icon, form.color.toUInt(),
            form.address.takeIf { hasAddresses && it.isNotEmpty() },
        )
        // The user may have left the form, or started another one, before the answer came.
        fun stillHere() = (top as? Screen.Edit)?.copy(dressing = form.dressing) == form
        change(Work.SavePocket) {
            ask { if (form.id == null) core.createPocket(draft) else core.updatePocket(form.id, draft) }
                .onSuccess {
                    reload()
                    if (stillHere()) stack = if (form.id == null) listOf(Screen.Home) else stack.dropLast(1)
                    say(if (form.id == null) t("สร้างกระเป๋า${draft.name}แล้ว", "${draft.name} created") else t("บันทึกแล้ว", "Saved"))
                }
                .onFailure { error ->
                    if (error is AsaneeException.AddressTaken && stillHere()) edit<Screen.Edit> { it.copy(check = NameCheck.Taken, dressing = false) }
                    else say(errorText(error))
                }
        }
    }

    fun askDelete() {
        if (!blocked(Need.CreateOrDelete)) sheet = Sheet.DeletePocket
    }

    fun deletePocket() {
        val id = (top as? Screen.Edit)?.id ?: return
        fun closeSheet() { if (sheet == Sheet.DeletePocket) sheet = null }
        change(Work.DeletePocket) {
            ask { core.deletePocket(id) }.onFailure { error ->
                closeSheet()
                reload()
                return@change say(
                    when (error) {
                        is AsaneeException.AlreadyPaid -> t("กระเป๋านี้มีรายการที่กำลังตรวจสอบ ลบได้เมื่อรู้ผลแล้ว", "A payment in this pocket is still being checked. You can delete it once that's settled.")
                        is AsaneeException.Insufficient -> t("เงินในกระเป๋าเพิ่งเปลี่ยน ลองลบอีกครั้ง", "This pocket's balance just changed. Try deleting it again.")
                        else -> errorText(error)
                    },
                )
            }
            reload()
            closeSheet()
            stack = stack.filterNot { (it as? Screen.Edit)?.id == id || (it as? Screen.Pocket)?.id == id }.ifEmpty { listOf(Screen.Home) }
            say(t("ลบแล้ว เงินย้ายไปที่ยังไม่จัด", "Deleted. Its money is in Unsorted now."))
        }
    }

    fun openMove(from: String? = null, to: String? = null) {
        if (blocked(Need.Move)) return
        push(Screen.Move(from ?: if ((snapshot?.loose ?: 0) > 0) LOOSE else firstPocket(), to))
    }

    /** From a payment the pocket cannot cover: a move that fills the gap and then comes back to the payment. */
    fun topUp() {
        val order = top as? Screen.Confirm ?: return
        if (blocked(Need.Move)) return
        val short = order.quote?.shortBy ?: 0
        val others = (listOf(pocket(LOOSE)) + snapshot?.pockets.orEmpty()).filter { it.id != order.payFrom }
        val from = others.first().takeIf { it.balance >= short } ?: others.maxBy { it.balance }
        push(Screen.Move(from.id, order.payFrom, Amount.of(short, money)))
    }

    fun move() {
        val form = top as? Screen.Move ?: return
        val to = form.to ?: return
        val sats = form.amount.sats(money)
        if (sats <= 0 || sats > pocket(form.from).balance || form.from == to || blocked(Need.Move)) return
        change(Work.Move) {
            val before = snapshot?.checking.orEmpty().map { it.id }
            ask { core.moveSats(form.from, to, sats) }.onFailure { return@change say(errorText(it)) }
            reload()
            // The core answers without an error even when it could not learn whether the money moved.
            val unsure = snapshot?.checking.orEmpty().any { it.kind == TxKind.MOVE && it.id !in before }
            if (top is Screen.Move) {
                val order = stack.dropLast(1).lastOrNull() as? Screen.Confirm
                if (order != null) stack = stack.dropLast(2) + order.copy(quote = null) else home()
            }
            say(if (unsure) t("กำลังตรวจสอบการย้าย ${money.full(sats)} ไป${nameOf(to)} อย่าเพิ่งย้ายซ้ำ", "Checking the move of ${money.full(sats)} to ${nameOf(to)}. Don't move it again yet.") else t("ย้าย ${money.full(sats)} ไป${nameOf(to)}แล้ว", "Moved ${money.full(sats)} to ${nameOf(to)}"))
        }
    }

    fun pick(use: PickFor, id: String) {
        sheet = null
        when (use) {
            PickFor.MoveFrom -> edit<Screen.Move> { it.copy(from = id, amount = it.amount.copy(exact = null)) }
            PickFor.MoveTo -> edit<Screen.Move> { it.copy(to = id) }
            PickFor.PayFrom -> edit<Screen.Confirm> { it.copy(payFrom = id, quote = null) }
            PickFor.ReceiveInto -> edit<Screen.Receive> { it.copy(pocket = id, addressQr = null) }
        }
    }

    // Receiving

    fun openReceive(id: String? = null) {
        val into = id ?: snapshot?.pockets?.firstOrNull()?.id ?: return say(t("สร้างกระเป๋าก่อน แล้วค่อยรับเงิน", "Create a pocket first, then receive money"))
        push(Screen.Receive(into, byAmount = !hasAddresses))
    }

    suspend fun loadAddressQr(id: String) {
        ask { core.addressQrText(id) }
            .onSuccess { text -> edit<Screen.Receive> { if (it.pocket == id) it.copy(addressQr = text) else it } }
            .onFailure { say(errorText(it)) }
    }

    fun makeInvoice() {
        val form = top as? Screen.Receive ?: return
        val sats = form.amount.sats(money)
        if (sats <= 0 || blocked(Need.Receive)) return
        change(Work.MakeInvoice) {
            ask { core.makeInvoice(form.pocket, sats) }
                .onSuccess { if ((top as? Screen.Receive)?.pocket == form.pocket) push(Screen.Invoice(form.pocket, it)) }
                .onFailure { say(errorText(it)) }
        }
    }

    /** True once the money is in. A failed look is only a missed one: the next comes in three seconds. */
    suspend fun invoiceArrived(screen: Screen.Invoice): Boolean {
        if (ask { core.invoicePaid(screen.invoice.paymentHash) }.getOrDefault(false).not()) return false
        reload()
        if (top == screen) stack = listOf(Screen.Home, Screen.Received(screen.pocket, screen.invoice.amount))
        else say(t("เงินเข้า ${money.full(screen.invoice.amount)}", "Received ${money.full(screen.invoice.amount)}"))
        return true
    }

    // Paying

    fun openScan(from: String? = null) {
        if (!blocked(Need.Send)) push(Screen.Scan(from ?: firstPocket()))
    }

    fun openPaste() {
        if (!blocked(Need.Send)) push(Screen.Paste(firstPocket()))
    }

    /** Between the camera and the text field, in place of each other. */
    fun switchPayInput() = when (val screen = top) {
        is Screen.Scan -> replaceTop(Screen.Paste(screen.payFrom))
        is Screen.Paste -> replaceTop(Screen.Scan(screen.payFrom))
        else -> Unit
    }

    fun readPayee(text: String) {
        val asked = top
        val from = when (asked) {
            is Screen.Scan -> asked.payFrom.takeIf { text != asked.tried } ?: return
            is Screen.Paste -> asked.payFrom
            else -> return
        }
        if (text.isBlank()) return
        change(Work.ReadPayee) {
            val result = ask { core.readPayee(text.trim()) }
            if (top != asked) return@change
            result.onSuccess { payee ->
                val fixed = payee.fixedAmount
                val next = if (fixed != null) Screen.Confirm(from, payee, fixed) else Screen.PayAmount(from, payee)
                // Going back to a camera still pointed at the same QR would jump straight here again.
                if (asked is Screen.Scan) replaceTop(next) else push(next)
            }.onFailure { error ->
                val problem = errorText(error)
                edit<Screen.Scan> { it.copy(tried = text, problem = problem) }
                edit<Screen.Paste> { it.copy(problem = problem) }
            }
        }
    }

    fun confirmAmount() {
        val form = top as? Screen.PayAmount ?: return
        val sats = form.amount.sats(money)
        if (sats > 0 && sats in form.payee.min..form.payee.max) push(Screen.Confirm(form.payFrom, form.payee, sats))
    }

    suspend fun loadQuote() {
        val order = top as? Screen.Confirm ?: return
        val result = ask { core.quote(order.payee.ticket, order.amount, order.payFrom) }
        edit<Screen.Confirm> {
            if (it.payFrom != order.payFrom || it.payee != order.payee || it.amount != order.amount) it
            else it.copy(quote = result.getOrNull(), problem = if (it.spent) it.problem else result.exceptionOrNull()?.let(::errorText))
        }
    }

    fun askToPay() {
        val order = top as? Screen.Confirm ?: return
        if (!order.payable || paying || blocked(Need.Send)) return
        if (!prefs.askBeforePay) return pay(order)
        noDeviceLock = false
        sheet = Sheet.Authenticate
        authorize()
    }

    fun authorize() {
        val order = top as? Screen.Confirm ?: return
        scope.launch {
            val passed = authenticate(order.question(money)) == Auth.Passed
            if (passed && sheet == Sheet.Authenticate && top == order) pay(order)
        }
    }

    private fun pay(order: Screen.Confirm) {
        if (paying) return
        paying = true
        sheet = null
        val wait = Screen.Paying(order)
        replaceTop(wait)
        scope.launch {
            val answer = ask { core.pay(order.payee.ticket, order.amount, order.payFrom) }
            reload()
            paying = false
            val error = answer.exceptionOrNull()
            if (error is AsaneeException.Unreachable) offline = true
            if (error is AsaneeException.AlreadyPaid) {
                if (top === wait) replaceTop(order.copy(quote = null, problem = errorText(error), spent = true)) else say(errorText(error))
                return@launch
            }
            val payment = answer.getOrNull()
            val outcome = when {
                payment != null -> payment.outcome
                // The contract: an error the core reports means nothing was sent. Anything else tells us nothing.
                error is AsaneeException -> PayOutcome.Failed(errorText(error))
                else -> PayOutcome.Checking
            }
            val result = Screen.PayResult(
                order.payee.name, order.payFrom, order.amount, feeOf(outcome, order.quote?.maxFee ?: 0), payment?.txId, outcome,
                order.takeIf { outcome is PayOutcome.Failed },
            )
            if (top === wait || top == Screen.Home) stack = listOf(Screen.Home, result) else say(resultText(result))
        }
    }

    private fun feeOf(outcome: PayOutcome, reserved: Long) = when (outcome) {
        is PayOutcome.Paid -> outcome.fee
        is PayOutcome.Failed -> 0
        PayOutcome.Checking -> reserved
    }

    private fun resultText(result: Screen.PayResult) = when (result.outcome) {
        is PayOutcome.Paid -> t("จ่ายให้ ${result.payee} สำเร็จ", "Paid ${result.payee}")
        is PayOutcome.Failed -> t("จ่ายให้ ${result.payee} ไม่สำเร็จ เงินยังอยู่ครบ", "Couldn't pay ${result.payee}. No money left your pocket.")
        PayOutcome.Checking -> t("กำลังตรวจสอบรายการจ่ายให้ ${result.payee} อย่าเพิ่งจ่ายซ้ำ", "Checking your payment to ${result.payee}. Don't pay again yet.")
    }

    fun retryPayment() {
        val order = (top as? Screen.PayResult)?.order ?: return
        if (!blocked(Need.Send)) replaceTop(order.copy(quote = null, problem = null))
    }

    fun openChecking(tx: Tx) {
        if (tx.kind == TxKind.MOVE) push(Screen.PayResult(nameOf(tx.toPocket ?: LOOSE), tx.pocket, tx.amount, tx.fee, tx.id, PayOutcome.Checking, move = true))
        else push(Screen.PayResult(tx.title.ifEmpty { t("ปลายทาง", "the recipient") }, tx.pocket, tx.amount, tx.fee, tx.id, PayOutcome.Checking))
    }

    fun recheck() {
        val shown = top as? Screen.PayResult ?: return
        val id = shown.txId ?: return
        change(Work.Recheck) {
            val outcome = ask { core.recheck(id) }.getOrElse { return@change say(errorText(it)) }
            reload()
            val fee = feeOf(outcome, shown.fee)
            edit<Screen.PayResult> { if (it.txId == id) it.copy(outcome = outcome, fee = fee) else it }
            if (outcome == PayOutcome.Checking) say(t("ยังไม่รู้ผล กลับมาเช็กใหม่ได้ทุกเมื่อ", "Still no result. You can check again any time."))
        }
    }

    // History

    fun openHistory() {
        val today = BangkokTime(now())
        push(Screen.History(today.year, today.month))
    }

    fun stepMonth(by: Int) = edit<Screen.History> {
        val month = it.year * 12 + it.month - 1 + by
        it.copy(year = month / 12, month = month % 12 + 1)
    }

    suspend fun loadHistory() {
        val shown = top as? Screen.History ?: return
        val filter = HistoryFilter(shown.year, shown.month.toUInt(), shown.pocket, shown.kind)
        ask { core.history(filter) }
            .onSuccess { found -> edit<Screen.History> { if (it.copy(result = null) == shown.copy(result = null)) it.copy(result = found) else it } }
            .onFailure { say(errorText(it)) }
    }

    private companion object {
        /** Past the pocket colours, which reads as the loose money's own. */
        const val NO_COLOR = 99u
        const val RATE_KEEPS = 3600L
        const val POCKET_TXS = 30
    }
}

private val ADDRESS_NAME = Regex("[a-z0-9._-]{2,}")
private val HOST = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+(:\\d+)?")

fun bareHost(server: String) = server.substringAfter("://").substringBefore('/').lowercase()

private fun serverProblem(typed: String): String? {
    val host = bareHost(typed)
    val local = host.substringBefore(':').let { it.endsWith(".local") || it.endsWith(".onion") }
    return when {
        !HOST.matches(host) -> t("ที่อยู่ยังไม่ครบ ตัวอย่าง lnbits.example.com", "The address isn't complete. Example: lnbits.example.com")
        typed.startsWith("http://", ignoreCase = true) && !local -> t("ที่อยู่นี้ไม่ปลอดภัย ต้องขึ้นต้นด้วย https://", "This address isn't secure. It must start with https://")
        else -> null
    }
}

/** What a button is waiting for, so that only that button says so. */
enum class Work { SwitchAccount, Disconnect, SavePocket, DeletePocket, Move, MakeInvoice, ReadPayee, Recheck }

val Screen.Edit.valid get() = name.isNotBlank() && check in setOf(NameCheck.None, NameCheck.Free, NameCheck.Unknown)

/** A bill has no payee, only words that whoever made it chose. */
fun Screen.Confirm.question(money: Money) =
    if (payee.kind == PayeeKind.INVOICE) t("จ่าย ${money.full(amount)} ตามบิล “${payee.name}”", "Pay ${money.full(amount)} for the bill “${payee.name}”") else t("จ่าย ${money.full(amount)} ให้ ${payee.name}", "Pay ${money.full(amount)} to ${payee.name}")

val Screen.Confirm.payable get() = !spent && problem == null && quote != null && quote.shortBy <= 0 && !quote.twinChecking

fun errorText(error: Throwable): String = when (error) {
    is AsaneeException.Unreachable -> t("ติดต่อ ${error.host} ไม่ได้ ดูว่ามือถือต่อเน็ตอยู่ แล้วลองอีกครั้ง", "Can't reach ${error.host}. Check that your phone is online and try again.")
    is AsaneeException.WrongPassword -> t("ชื่อผู้ใช้หรือรหัสผ่านไม่ถูก ลองใส่ใหม่อีกครั้ง", "Wrong username or password. Try again.")
    is AsaneeException.WrongCode -> t("รหัสไม่ถูก ลองดูในแอปอีกครั้ง", "Wrong code. Look in your authenticator app again.")
    is AsaneeException.CodeExpired -> t("รหัสหมดเวลาแล้ว เข้าสู่ระบบอีกครั้ง", "The code expired. Log in again.")
    is AsaneeException.TwoFactorNotSetUp -> t("บัญชีนี้ต้องตั้ง 2FA ก่อน", "This account needs 2FA set up first")
    is AsaneeException.TokenRefused -> t("token นี้ใช้ไม่ได้หรือหมดอายุแล้ว", "This token doesn't work or has expired")
    is AsaneeException.BadConnectionLink -> t("ลิงก์ NWC นี้ใช้ไม่ได้", "This NWC link doesn't work")
    is AsaneeException.SessionExpired -> t("การเชื่อมต่อหมดอายุ เข้าสู่ระบบใหม่ก่อน", "Your connection expired. Log in again first.")
    is AsaneeException.AddressTaken -> t("ชื่อนี้มีคนใช้แล้ว", "This name is taken")
    is AsaneeException.Insufficient -> t("เงินไม่พอ ขาดอีก ${grouped(error.shortBy)} sats", "Not enough money. You need ${grouped(error.shortBy)} sats more.")
    is AsaneeException.OutOfRange -> t("จำนวนต้องอยู่ระหว่าง ${grouped(error.min)} ถึง ${grouped(error.max)} sats", "The amount must be between ${grouped(error.min)} and ${grouped(error.max)} sats")
    is AsaneeException.NotPayable -> t("อ่านข้อมูลนี้ไม่ออก ลองคัดลอกมาใหม่ทั้งหมด", "Can't read this. Copy all of it again.")
    is AsaneeException.InvoiceExpired -> t("บิลนี้หมดอายุแล้ว ขอบิลใหม่จากคนรับเงิน", "This bill has expired. Ask for a new one.")
    is AsaneeException.AlreadyPaid -> t("บิลนี้จ่ายไปแล้วหรือกำลังตรวจสอบอยู่ อย่าจ่ายซ้ำ", "This bill is already paid or still being checked. Don't pay it again.")
    is AsaneeException.Unsupported -> t("กระเป๋าที่เชื่อมไว้ยังทำแบบนี้ไม่ได้", "Your connected wallet can't do this yet")
    is AsaneeException.Service -> t("บริการที่เชื่อมไว้แจ้งว่า ${error.reason}", "Your wallet service says: ${error.reason}")
    is AsaneeException.Payee -> t("ปลายทางแจ้งว่า “${error.reason}”", "The recipient says: “${error.reason}”")
    is AsaneeException.ConnectedElsewhere -> t("บัญชีนี้เชื่อมผ่าน ${error.host} อยู่แล้ว ยกเลิกการเชื่อมต่อนั้นก่อน", "This account is already connected through ${error.host}. Disconnect that one first.")
    is AsaneeException.AwaitingPayment -> t("กระเป๋านี้มี QR รับเงินที่ยังจ่ายเข้ามาได้ ลบได้หลัง ${BangkokTime(error.until).time}", "A QR for this pocket can still be paid. You can delete it after ${BangkokTime(error.until).time}.")
    is AsaneeException.Database -> t("อ่านข้อมูลในเครื่องไม่ได้ ปิดแอปแล้วเปิดใหม่", "Can't read the data on this phone. Close the app and open it again.")
    else -> t("มีบางอย่างผิดพลาด ลองอีกครั้ง", "Something went wrong. Try again.")
}
