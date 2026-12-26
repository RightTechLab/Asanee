package com.asanee.app

import com.asanee.ffi.AddressCheck
import com.asanee.ffi.Backend
import com.asanee.ffi.ImportPreview
import com.asanee.ffi.PayOutcome
import com.asanee.ffi.Payee
import com.asanee.ffi.Quote
import com.asanee.ffi.Tx
import com.asanee.ffi.TxKind

/** Where the user is, with everything that screen holds, typed text included. [AppState] keeps a stack of these. */
sealed interface Screen {
    data class Start(val service: Backend = Backend.LNBITS) : Screen
    data class Server(val address: String = "", val problem: String? = null) : Screen

    /** `renews` is the account whose session expired, or null while adding one. */
    data class Login(
        val server: String,
        val renews: String? = null,
        val username: String = "",
        val password: String = "",
        val problem: LoginProblem? = null,
    ) : Screen
    data class Code(val server: String, val renews: String?, val ticket: String, val code: String = "", val wrong: Boolean = false) : Screen
    data class Token(val server: String, val renews: String?, val token: String = "", val refused: Boolean = false) : Screen
    data class TwoFactorMissing(val server: String) : Screen
    data class Import(val ticket: String, val preview: ImportPreview, val skipped: Set<String> = emptySet()) : Screen
    data class Nwc(val renews: String? = null, val link: String = "") : Screen
    class Connecting(val service: Backend) : Screen
    data class ConnectFailed(val title: String, val body: String, val tips: List<String> = emptyList()) : Screen
    data object Connected : Screen

    data object Home : Screen
    data class Pocket(val id: String, val txs: List<Tx>? = null) : Screen

    /** One draft for both steps: `dressing` is the second one, where the icon and the colour are picked. */
    data class Edit(
        val id: String?,
        val name: String = "",
        val icon: String = "bag",
        val color: Int = 0,
        val goal: String = "",
        val address: String = "",
        val savedAddress: String = "",
        val check: NameCheck = NameCheck.None,
        val dressing: Boolean = false,
    ) : Screen
    data class Move(val from: String, val to: String?, val amount: Amount = Amount()) : Screen

    data class Receive(val pocket: String, val byAmount: Boolean, val amount: Amount = Amount(), val addressQr: String? = null) : Screen
    data class Invoice(val pocket: String, val invoice: com.asanee.ffi.Invoice) : Screen
    data class Received(val pocket: String, val amount: Long) : Screen

    /** `tried` is the last QR that failed, so the camera does not submit it again and again. */
    data class Scan(val payFrom: String, val tried: String? = null, val problem: String? = null) : Screen
    data class Paste(val payFrom: String, val text: String = "", val problem: String? = null) : Screen
    data class PayAmount(val payFrom: String, val payee: Payee, val amount: Amount = Amount()) : Screen
    /** `spent`: the core took this payee's ticket for good, so nothing here may pay again. */
    data class Confirm(
        val payFrom: String,
        val payee: Payee,
        val amount: Long,
        val quote: Quote? = null,
        val problem: String? = null,
        val spent: Boolean = false,
    ) : Screen
    class Paying(val order: Confirm) : Screen

    /** `txId` is null when the core broke mid-payment and gave no answer. `order` is what a retry sends again, and is null where none is allowed. */
    data class PayResult(
        val payee: String,
        val pocket: String,
        val amount: Long,
        val fee: Long,
        val txId: String?,
        val outcome: PayOutcome,
        val order: Confirm? = null,
        /** A move between pockets whose outcome is not known, rather than a payment to someone. */
        val move: Boolean = false,
    ) : Screen

    data class History(
        val year: Int,
        val month: Int,
        val pocket: String? = null,
        val kind: TxKind? = null,
        val result: com.asanee.ffi.History? = null,
    ) : Screen
    data object Settings : Screen
}

enum class LoginProblem { WrongPassword, CodeExpired }

/** What the line under the address field says. */
enum class NameCheck {
    None, Busy, Free, Taken, Invalid, Unknown;

    companion object {
        fun of(check: AddressCheck) = when (check) {
            AddressCheck.FREE -> Free
            AddressCheck.TAKEN -> Taken
            AddressCheck.INVALID -> Invalid
            AddressCheck.UNKNOWN -> Unknown
        }
    }
}

enum class PickFor { MoveFrom, MoveTo, PayFrom, ReceiveInto }

sealed interface Sheet {
    data class Pick(val use: PickFor) : Sheet
    data object Authenticate : Sheet
    data object DeletePocket : Sheet
    data object Accounts : Sheet
    data object Disconnect : Sheet
}
