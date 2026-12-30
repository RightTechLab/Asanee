package com.asanee.app

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import com.asanee.ffi.Account
import com.asanee.ffi.AddressCheck
import com.asanee.ffi.AsaneeException
import com.asanee.ffi.AsaneeInterface
import com.asanee.ffi.Backend
import com.asanee.ffi.History
import com.asanee.ffi.HistoryFilter
import com.asanee.ffi.ImportPreview
import com.asanee.ffi.ImportWallet
import com.asanee.ffi.Income
import com.asanee.ffi.Invoice
import com.asanee.ffi.Language
import com.asanee.ffi.LoginStep
import com.asanee.ffi.PayOutcome
import com.asanee.ffi.Payee
import com.asanee.ffi.PayeeKind
import com.asanee.ffi.Payment
import com.asanee.ffi.Pocket
import com.asanee.ffi.PocketDraft
import com.asanee.ffi.Prefs
import com.asanee.ffi.Quote
import com.asanee.ffi.Snapshot
import com.asanee.ffi.Theme
import com.asanee.ffi.Tx
import com.asanee.ffi.TxKind
import com.asanee.ffi.TxState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

private const val DAY = 86_400L
private const val CHRISTMAS = 20_812L

/** Bangkok time on a day of December 2026, or before it with a negative day. */
fun december(day: Int, hour: Int, minute: Int) = (CHRISTMAS + day - 25) * DAY + (hour - 7) * 3600 + minute * 60
val NOW = december(25, 17, 52)

class Book(val account: Account, val domain: String?, var loose: Long, var pockets: List<Pocket>, var txs: List<Tx>) {
    val total get() = loose + pockets.sumOf { it.balance }

    fun add(id: String, sats: Long) {
        if (id == LOOSE) loose += sats
        else pockets = pockets.map { if (it.id == id) it.copy(balance = it.balance + sats) else it }
    }
}

private fun tx(id: Int, kind: TxKind, pocket: String, title: String, amount: Long, fee: Long, at: Long, to: String? = null) =
    Tx("tx$id", kind, TxState.SETTLED, pocket, to, title, amount, fee, at)

fun lnbitsBook() = Book(
    Account("a1", "บัญชีหลัก", Backend.LNBITS, "lnbits.example.com", 0, true), "example.com", 60_000,
    listOf(
        Pocket("d", "ใช้จ่าย", 48_500, 0, "bag", 0u, "daily@example.com"),
        Pocket("t", "เก็บเที่ยว", 215_000, 500_000, "case", 7u, "trip@example.com"),
        Pocket("h", "ค่าบ้าน", 640_000, 800_000, "home", 3u, "home@example.com"),
        Pocket("e", "ฉุกเฉิน", 300_000, 1_000_000, "brolly", 4u, null),
        Pocket("g", "ของขวัญ", 36_500, 0, "gift", 6u, "gift@example.com"),
    ),
    listOf(
        tx(1, TxKind.OUT, "d", "ร้านกาแฟปากซอย", 2_100, 3, december(25, 14, 12)),
        tx(2, TxKind.IN, "t", "เงินเข้า", 15_000, 0, december(25, 9, 30)),
        tx(3, TxKind.OUT, "g", "ของขวัญปีใหม่", 12_000, 8, december(24, 19, 5)),
        tx(4, TxKind.MOVE, LOOSE, "", 40_000, 0, december(23, 20, 41), "h"),
        tx(5, TxKind.IN, LOOSE, "เงินเข้า", 100_000, 0, december(20, 11, 0)),
        tx(6, TxKind.OUT, "d", "ร้านข้าวแกง", 1_850, 2, december(18, 12, 24)),
        tx(7, TxKind.MOVE, LOOSE, "", 20_000, 0, december(12, 8, 15), "t"),
        tx(8, TxKind.IN, "h", "เงินเข้า", 50_000, 0, december(-2, 10, 2)),
        tx(9, TxKind.OUT, "d", "ค่าอินเทอร์เน็ต", 19_900, 12, december(-8, 18, 30)),
        tx(10, TxKind.IN, "t", "เงินเข้า", 30_000, 0, december(-15, 13, 47)),
        tx(11, TxKind.MOVE, LOOSE, "", 25_000, 0, december(-27, 9, 9), "e"),
    ),
)

fun nwcBook() = Book(
    Account("a2", "บัญชีร้าน", Backend.NWC, "relay.example.com", 0, true), null, 22_000,
    listOf(Pocket("s", "เงินทอนร้าน", 60_000, 0, "cup", 5u, null)),
    listOf(tx(21, TxKind.IN, "s", "เงินเข้า", 8_000, 0, december(25, 10, 20))),
)

val SHOP = Payee("shop", PayeeKind.INVOICE, "ร้านกาแฟปากซอย", "ลาเต้เย็น 2 แก้ว", 4_200, 4_200, 4_200)
val FRIEND = Payee("friend", PayeeKind.ADDRESS, "somying@example.com", null, null, 1, 1_000_000)

/** Asanee's core in memory, holding the data the design was drawn with. Tests set what it answers next. */
class FakeCore(vararg start: Book) : AsaneeInterface {
    val books = start.toMutableList()
    var current = 0
    val book get() = books[current]

    /** What a call throws, by its name, until removed. */
    val errors = mutableMapOf<String, AsaneeException>()
    val calls = mutableListOf<String>()
    var expired = false
    var refreshedAt: Long? = december(25, 17, 40)
    var needsCode = true
    var outcome: PayOutcome = PayOutcome.Paid(5)
    var movesUnsure = false
    var paidInvoice = false
    var rate = 3_000_000.0
    var income = emptyList<Income>()
    var stored = Prefs(lockOnOpen = false, askBeforePay = true, hideOnOpen = false, bahtFirst = false, notify = false, theme = Theme.DARK, language = Language.THAI)

    private fun call(name: String) {
        calls += name
        errors[name]?.let { throw it }
    }

    override fun accounts() = books.mapIndexed { i, it -> it.account.copy(total = it.total, active = i == current) }
    override fun activate(accountId: String) { current = books.indexOfFirst { it.account.id == accountId } }
    override fun disconnect(accountId: String) { books.removeAll { it.account.id == accountId }; current = 0 }
    override fun prefs() = stored
    override fun setPrefs(prefs: Prefs) { stored = prefs }

    override fun checkServer(address: String): String { call("checkServer"); return "https://" + address.substringAfter("://") }
    override fun login(server: String, username: String, password: String): LoginStep {
        call("login")
        return if (needsCode) LoginStep.NeedsCode("ticket") else LoginStep.Ready("ticket")
    }
    override fun submitCode(ticket: String, code: String) = call("submitCode")
    override fun useToken(server: String, token: String): String { call("useToken"); return "ticket" }
    override fun cancelLogin(ticket: String) = call("cancelLogin")
    override fun importPreview(ticket: String) = ImportPreview(
        ImportWallet("main", "LNbits wallet", 60_000),
        lnbitsBook().pockets.map { ImportWallet(it.id, it.name, it.balance) } + ImportWallet("x", "ทดสอบ", 1_200),
    )
    override fun finishImport(ticket: String, walletIds: List<String>): Account {
        call("finishImport")
        books += lnbitsBook().also { b -> b.pockets = b.pockets.filter { it.id in walletIds } }
        current = books.lastIndex
        return book.account
    }
    override fun connectNwc(link: String): Account {
        call("connectNwc")
        if (!link.startsWith("nostr+walletconnect://")) throw AsaneeException.BadConnectionLink()
        books += nwcBook()
        current = books.lastIndex
        return book.account
    }
    override fun renewSession(accountId: String, ticket: String) { call("renewSession"); expired = false }
    override fun renewNwc(accountId: String, link: String) { call("renewNwc"); expired = false }

    override fun snapshot(): Snapshot? {
        if (books.isEmpty()) return null
        val b = book
        return Snapshot(b.account.copy(total = b.total), b.domain, b.total, b.loose, b.pockets, b.txs.filter { it.state == TxState.CHECKING }, refreshedAt, expired)
    }
    override fun refresh(): List<Income> { call("refresh"); return income.also { income = emptyList() } }
    override fun lookForIncome(): List<Income> { call("lookForIncome"); return income }
    override fun note(what: String) = Unit
    override fun btcThb(): Double { call("btcThb"); return rate }

    override fun checkAddressName(name: String): AddressCheck {
        call("checkAddressName")
        return if (name in listOf("bitcoin", "somchai", "save", "travel")) AddressCheck.TAKEN else AddressCheck.FREE
    }
    private fun Pocket.with(draft: PocketDraft) = copy(
        name = draft.name, goal = draft.goal, icon = draft.icon, color = draft.color, address = draft.addressName?.let { "$it@${book.domain}" },
    )
    override fun createPocket(draft: PocketDraft): Pocket {
        call("createPocket")
        val made = Pocket("new", "", 0, 0, "", 0u, null).with(draft)
        book.pockets += made
        return made
    }
    override fun updatePocket(pocketId: String, draft: PocketDraft): Pocket {
        call("updatePocket")
        book.pockets = book.pockets.map { if (it.id == pocketId) it.with(draft) else it }
        return book.pockets.first { it.id == pocketId }
    }
    override fun deletePocket(pocketId: String) {
        call("deletePocket")
        book.loose += book.pockets.first { it.id == pocketId }.balance
        book.pockets = book.pockets.filter { it.id != pocketId }
    }
    override fun moveSats(from: String, to: String, amount: Long) {
        call("moveSats")
        book.add(from, -amount)
        if (!movesUnsure) book.add(to, amount)
        book.txs = listOf(Tx("m${book.txs.size}", TxKind.MOVE, if (movesUnsure) TxState.CHECKING else TxState.SETTLED, from, to, "", amount, 0, NOW)) + book.txs
    }
    override fun history(filter: HistoryFilter): History {
        fun month(tx: Tx) = BangkokTime(tx.at).let { it.year * 12 + it.month }
        val shown = filter.year * 12 + filter.month.toInt()
        val mine = book.txs.filter { filter.pocket == null || it.pocket == filter.pocket || it.toPocket == filter.pocket }
        val here = mine.filter { month(it) == shown }
        return History(
            here.filter { filter.kind == null || it.kind == filter.kind },
            here.filter { it.kind == TxKind.IN }.sumOf { it.amount }, here.filter { it.kind == TxKind.OUT }.sumOf { it.amount + it.fee },
            mine.any { month(it) < shown }, shown < NOW.let { BangkokTime(it).year * 12 + BangkokTime(it).month },
        )
    }

    override fun addressQrText(pocketId: String) = book.pockets.first { it.id == pocketId }.address?.let { "lightning:$it" }
    override fun makeInvoice(pocketId: String, amount: Long): Invoice {
        call("makeInvoice")
        return Invoice("lnbc100u1p" + "5k2v8q7x0r3m9".repeat(16), "hash", amount, NOW + 600)
    }
    override fun invoicePaid(paymentHash: String) = paidInvoice

    override fun readPayee(text: String): Payee {
        call("readPayee")
        return if (text.startsWith("lnbc")) SHOP else if ('@' in text) FRIEND else throw AsaneeException.NotPayable()
    }
    private fun maxFee(amount: Long) = (amount * 3 + 999) / 1000
    private fun balance(id: String) = if (id == LOOSE) book.loose else book.pockets.first { it.id == id }.balance
    override fun quote(ticket: String, amount: Long, pocketId: String): Quote {
        call("quote")
        val left = balance(pocketId) - amount - maxFee(amount)
        val name = if (ticket == SHOP.ticket) SHOP.name else FRIEND.name
        return Quote(amount, maxFee(amount), maxOf(0, -left), left, book.txs.any { it.state == TxState.CHECKING && it.amount == amount && it.title == name })
    }
    override fun pay(ticket: String, amount: Long, pocketId: String): Payment {
        call("pay")
        val result = outcome
        val fee = if (result is PayOutcome.Paid) result.fee else maxFee(amount)
        if (result !is PayOutcome.Failed) {
            val name = if (ticket == SHOP.ticket) SHOP.name else FRIEND.name
            book.add(pocketId, -amount - fee)
            book.txs = listOf(Tx("paid", TxKind.OUT, if (result is PayOutcome.Paid) TxState.SETTLED else TxState.CHECKING, pocketId, null, name, amount, fee, NOW)) + book.txs
        }
        return Payment("paid", result)
    }
    override fun recheck(txId: String): PayOutcome {
        call("recheck")
        val tx = book.txs.first { it.id == txId }
        when (val result = outcome) {
            is PayOutcome.Paid -> { book.add(tx.pocket, tx.fee - result.fee); book.txs = book.txs.map { if (it.id == txId) it.copy(state = TxState.SETTLED, fee = result.fee) else it } }
            is PayOutcome.Failed -> { book.add(tx.pocket, tx.amount + tx.fee); book.txs = book.txs.filter { it.id != txId } }
            PayOutcome.Checking -> Unit
        }
        return outcome
    }
}

class FakePlatform : Platform {
    override val reduceMotion = true
    override var closingStopsNotices = true
    var auth = Auth.Passed
    var asked = 0
    /** Keeps the prompt open until completed. */
    var prompt: CompletableDeferred<Auth>? = null
    var clipboard: String? = null
    var secret = false
    var noticesAllowed = true
    var watching = false
    var shown: Theme? = null
    var cameraProblem: CameraProblem? = null
    /** Shows a QR to the camera on screen. */
    var scan: (String) -> Unit = {}

    override suspend fun authenticate(reason: String): Auth { asked++; return prompt?.await() ?: auth }
    override fun copy(text: String, expiresAt: Long?) { clipboard = text }
    override fun paste() = clipboard
    override fun clearPasted() { clipboard = null }
    override fun openUrl(url: String) = Unit
    override fun openAppSettings() = Unit
    override fun setSecret(on: Boolean) { secret = on }
    override suspend fun allowNotices() = noticesAllowed
    override fun watchIncome(on: Boolean) { watching = on }
    override fun showTheme(theme: Theme) { shown = theme }

    @Composable
    override fun Camera(modifier: Modifier, onText: (String) -> Unit, onProblem: (CameraProblem) -> Unit) {
        SideEffect { scan = onText }
        LaunchedEffect(Unit) { cameraProblem?.let(onProblem) }
        Box(modifier)
    }
}

/** Runs work at once, or keeps it waiting while `held`, as a slow network does. */
class HeldDispatcher : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    var held = false

    override fun isDispatchNeeded(context: CoroutineContext) = held
    override fun dispatch(context: CoroutineContext, block: Runnable) { waiting += block }

    fun release() {
        held = false
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
    }
}
