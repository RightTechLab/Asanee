

@file:Suppress("RemoveRedundantBackticks")

package com.asanee.ffi

// Common helper code.
//
// Ideally this would live in a separate .kt file where it can be unittested etc
// in isolation, and perhaps even published as a re-useable package.
//
// However, it's important that the details of how this helper code works (e.g. the
// way that different builtin types are passed across the FFI) exactly match what's
// expected by the Rust code on the other side of the interface. In practice right
// now that means coming from the exact some version of `uniffi` that was used to
// compile the Rust component. The easiest way to ensure this is to bundle the Kotlin
// helpers directly inline like we're doing here.

public class InternalException(message: String) : kotlin.Exception(message)

// Public interface members begin here.


// Interface implemented by anything that can contain an object reference.
//
// Such types expose a `destroy()` method that must be called to cleanly
// dispose of the contained objects. Failure to call this method may result
// in memory leaks.
//
// The easiest way to ensure this method is called is to use the `.use`
// helper method to execute a block and destroy the object at the end.
@OptIn(ExperimentalStdlibApi::class)
public interface Disposable : AutoCloseable {
    public fun destroy()
    override fun close(): Unit = destroy()
    public companion object {
        internal fun destroy(vararg args: Any?) {
            for (arg in args) {
                when (arg) {
                    is Disposable -> arg.destroy()
                    is ArrayList<*> -> {
                        for (idx in arg.indices) {
                            val element = arg[idx]
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Map<*, *> -> {
                        for (element in arg.values) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Array<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Iterable<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(kotlin.contracts.ExperimentalContracts::class)
public inline fun <T : Disposable?, R> T.use(block: (T) -> R): R {
    kotlin.contracts.contract {
        callsInPlace(block, kotlin.contracts.InvocationKind.EXACTLY_ONCE)
    }
    return try {
        block(this)
    } finally {
        try {
            // N.B. our implementation is on the nullable type `Disposable?`.
            this?.destroy()
        } catch (e: Throwable) {
            // swallow
        }
    }
}

/** Used to instantiate an interface without an actual pointer, for fakes in tests, mostly. */
public object NoPointer















/**
 * The whole app behind the UI. Calls marked "network" block until an answer or a deadline.
 */
public interface AsaneeInterface {
    
    @Throws(AsaneeException::class)
    public fun `accounts`(): List<Account>
    
    @Throws(AsaneeException::class)
    public fun `activate`(`accountId`: kotlin.String)
    
    /**
     * What the QR of a pocket's Lightning address holds; `None` when it has no address.
     */
    @Throws(AsaneeException::class)
    public fun `addressQrText`(`pocketId`: kotlin.String): kotlin.String?
    
    /**
     * Network, cached for 30 seconds. Baht per bitcoin.
     */
    @Throws(AsaneeException::class)
    public fun `btcThb`(): kotlin.Double
    
    /**
     * Drops a login that the user gave up, and its password. Waits for a `submit_code` that is under way.
     */
    public fun `cancelLogin`(`ticket`: kotlin.String)
    
    /**
     * Network on LNbits.
     */
    @Throws(AsaneeException::class)
    public fun `checkAddressName`(`name`: kotlin.String): AddressCheck
    
    /**
     * Network. The normalized server address when an LNbits answers there.
     */
    @Throws(AsaneeException::class)
    public fun `checkServer`(`address`: kotlin.String): kotlin.String
    
    /**
     * Network. Makes and activates an NWC account.
     */
    @Throws(AsaneeException::class)
    public fun `connectNwc`(`link`: kotlin.String): Account
    
    /**
     * Network on LNbits.
     */
    @Throws(AsaneeException::class)
    public fun `createPocket`(`draft`: PocketDraft): Pocket
    
    /**
     * Network on LNbits. The pocket's money moves to loose first; if that fails nothing is deleted.
     */
    @Throws(AsaneeException::class)
    public fun `deletePocket`(`pocketId`: kotlin.String)
    
    /**
     * Forgets the account and its credentials on this device. Money and wallets stay on the service, and so does the
     * LNbits token, until the next login to the same account with a password cancels it.
     */
    @Throws(AsaneeException::class)
    public fun `disconnect`(`accountId`: kotlin.String)
    
    /**
     * Network. Makes and activates an account with the chosen wallets as pockets.
     */
    @Throws(AsaneeException::class)
    public fun `finishImport`(`ticket`: kotlin.String, `walletIds`: List<kotlin.String>): Account
    
    @Throws(AsaneeException::class)
    public fun `history`(`filter`: HistoryFilter): History
    
    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public fun `importPreview`(`ticket`: kotlin.String): ImportPreview
    
    /**
     * Network. Credits the pocket once when it is.
     */
    @Throws(AsaneeException::class)
    public fun `invoicePaid`(`paymentHash`: kotlin.String): kotlin.Boolean
    
    /**
     * Network. The password is used once and never stored.
     */
    @Throws(AsaneeException::class)
    public fun `login`(`server`: kotlin.String, `username`: kotlin.String, `password`: kotlin.String): LoginStep
    
    /**
     * Network. Refreshes every account and returns the money that came in since something last looked.
     */
    @Throws(AsaneeException::class)
    public fun `lookForIncome`(): List<Income>
    
    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public fun `makeInvoice`(`pocketId`: kotlin.String, `amount`: kotlin.Long): Invoice
    
    /**
     * Network on LNbits. Either end may be `loose_id()`.
     */
    @Throws(AsaneeException::class)
    public fun `moveSats`(`from`: kotlin.String, `to`: kotlin.String, `amount`: kotlin.Long)
    
    /**
     * Adds a line to the journal of the background search for income. Must not hold a credential or an amount.
     */
    public fun `note`(`what`: kotlin.String)
    
    /**
     * Network. An error means nothing was sent.
     */
    @Throws(AsaneeException::class)
    public fun `pay`(`ticket`: kotlin.String, `amount`: kotlin.Long, `pocketId`: kotlin.String): Payment
    
    @Throws(AsaneeException::class)
    public fun `prefs`(): Prefs
    
    /**
     * Without the network.
     */
    @Throws(AsaneeException::class)
    public fun `quote`(`ticket`: kotlin.String, `amount`: kotlin.Long, `pocketId`: kotlin.String): Quote
    
    /**
     * Network for a Lightning address or an LNURL.
     */
    @Throws(AsaneeException::class)
    public fun `readPayee`(`text`: kotlin.String): Payee
    
    /**
     * Network. Looks up a payment that was `Checking`; never sends anything.
     */
    @Throws(AsaneeException::class)
    public fun `recheck`(`txId`: kotlin.String): PayOutcome
    
    /**
     * Network. Balances, new transactions and unresolved payments of the active account. Returns the money that came
     * in since something last looked.
     */
    @Throws(AsaneeException::class)
    public fun `refresh`(): List<Income>
    
    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public fun `renewNwc`(`accountId`: kotlin.String, `link`: kotlin.String)
    
    /**
     * Network. Gives an account whose session expired the credentials of a ready ticket.
     */
    @Throws(AsaneeException::class)
    public fun `renewSession`(`accountId`: kotlin.String, `ticket`: kotlin.String)
    
    @Throws(AsaneeException::class)
    public fun `setPrefs`(`prefs`: Prefs)
    
    /**
     * The active account as last seen, without the network. `None` when no account is connected.
     */
    @Throws(AsaneeException::class)
    public fun `snapshot`(): Snapshot?
    
    /**
     * Network. On `WrongCode` the ticket stays usable; on `CodeExpired` it does not.
     */
    @Throws(AsaneeException::class)
    public fun `submitCode`(`ticket`: kotlin.String, `code`: kotlin.String)
    
    /**
     * Network when the name or address changes.
     */
    @Throws(AsaneeException::class)
    public fun `updatePocket`(`pocketId`: kotlin.String, `draft`: PocketDraft): Pocket
    
    /**
     * Network. Returns a ready ticket.
     */
    @Throws(AsaneeException::class)
    public fun `useToken`(`server`: kotlin.String, `token`: kotlin.String): kotlin.String
    
    public companion object
}


/**
 * The whole app behind the UI. Calls marked "network" block until an answer or a deadline.
 */
public expect open class Asanee: Disposable, AsaneeInterface {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    public constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    @Throws(AsaneeException::class)
    public override fun `accounts`(): List<Account>
    
    @Throws(AsaneeException::class)
    public override fun `activate`(`accountId`: kotlin.String)
    
    /**
     * What the QR of a pocket's Lightning address holds; `None` when it has no address.
     */
    @Throws(AsaneeException::class)
    public override fun `addressQrText`(`pocketId`: kotlin.String): kotlin.String?
    
    /**
     * Network, cached for 30 seconds. Baht per bitcoin.
     */
    @Throws(AsaneeException::class)
    public override fun `btcThb`(): kotlin.Double
    
    /**
     * Drops a login that the user gave up, and its password. Waits for a `submit_code` that is under way.
     */
    public override fun `cancelLogin`(`ticket`: kotlin.String)
    
    /**
     * Network on LNbits.
     */
    @Throws(AsaneeException::class)
    public override fun `checkAddressName`(`name`: kotlin.String): AddressCheck
    
    /**
     * Network. The normalized server address when an LNbits answers there.
     */
    @Throws(AsaneeException::class)
    public override fun `checkServer`(`address`: kotlin.String): kotlin.String
    
    /**
     * Network. Makes and activates an NWC account.
     */
    @Throws(AsaneeException::class)
    public override fun `connectNwc`(`link`: kotlin.String): Account
    
    /**
     * Network on LNbits.
     */
    @Throws(AsaneeException::class)
    public override fun `createPocket`(`draft`: PocketDraft): Pocket
    
    /**
     * Network on LNbits. The pocket's money moves to loose first; if that fails nothing is deleted.
     */
    @Throws(AsaneeException::class)
    public override fun `deletePocket`(`pocketId`: kotlin.String)
    
    /**
     * Forgets the account and its credentials on this device. Money and wallets stay on the service, and so does the
     * LNbits token, until the next login to the same account with a password cancels it.
     */
    @Throws(AsaneeException::class)
    public override fun `disconnect`(`accountId`: kotlin.String)
    
    /**
     * Network. Makes and activates an account with the chosen wallets as pockets.
     */
    @Throws(AsaneeException::class)
    public override fun `finishImport`(`ticket`: kotlin.String, `walletIds`: List<kotlin.String>): Account
    
    @Throws(AsaneeException::class)
    public override fun `history`(`filter`: HistoryFilter): History
    
    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public override fun `importPreview`(`ticket`: kotlin.String): ImportPreview
    
    /**
     * Network. Credits the pocket once when it is.
     */
    @Throws(AsaneeException::class)
    public override fun `invoicePaid`(`paymentHash`: kotlin.String): kotlin.Boolean
    
    /**
     * Network. The password is used once and never stored.
     */
    @Throws(AsaneeException::class)
    public override fun `login`(`server`: kotlin.String, `username`: kotlin.String, `password`: kotlin.String): LoginStep
    
    /**
     * Network. Refreshes every account and returns the money that came in since something last looked.
     */
    @Throws(AsaneeException::class)
    public override fun `lookForIncome`(): List<Income>
    
    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public override fun `makeInvoice`(`pocketId`: kotlin.String, `amount`: kotlin.Long): Invoice
    
    /**
     * Network on LNbits. Either end may be `loose_id()`.
     */
    @Throws(AsaneeException::class)
    public override fun `moveSats`(`from`: kotlin.String, `to`: kotlin.String, `amount`: kotlin.Long)
    
    /**
     * Adds a line to the journal of the background search for income. Must not hold a credential or an amount.
     */
    public override fun `note`(`what`: kotlin.String)
    
    /**
     * Network. An error means nothing was sent.
     */
    @Throws(AsaneeException::class)
    public override fun `pay`(`ticket`: kotlin.String, `amount`: kotlin.Long, `pocketId`: kotlin.String): Payment
    
    @Throws(AsaneeException::class)
    public override fun `prefs`(): Prefs
    
    /**
     * Without the network.
     */
    @Throws(AsaneeException::class)
    public override fun `quote`(`ticket`: kotlin.String, `amount`: kotlin.Long, `pocketId`: kotlin.String): Quote
    
    /**
     * Network for a Lightning address or an LNURL.
     */
    @Throws(AsaneeException::class)
    public override fun `readPayee`(`text`: kotlin.String): Payee
    
    /**
     * Network. Looks up a payment that was `Checking`; never sends anything.
     */
    @Throws(AsaneeException::class)
    public override fun `recheck`(`txId`: kotlin.String): PayOutcome
    
    /**
     * Network. Balances, new transactions and unresolved payments of the active account. Returns the money that came
     * in since something last looked.
     */
    @Throws(AsaneeException::class)
    public override fun `refresh`(): List<Income>
    
    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public override fun `renewNwc`(`accountId`: kotlin.String, `link`: kotlin.String)
    
    /**
     * Network. Gives an account whose session expired the credentials of a ready ticket.
     */
    @Throws(AsaneeException::class)
    public override fun `renewSession`(`accountId`: kotlin.String, `ticket`: kotlin.String)
    
    @Throws(AsaneeException::class)
    public override fun `setPrefs`(`prefs`: Prefs)
    
    /**
     * The active account as last seen, without the network. `None` when no account is connected.
     */
    @Throws(AsaneeException::class)
    public override fun `snapshot`(): Snapshot?
    
    /**
     * Network. On `WrongCode` the ticket stays usable; on `CodeExpired` it does not.
     */
    @Throws(AsaneeException::class)
    public override fun `submitCode`(`ticket`: kotlin.String, `code`: kotlin.String)
    
    /**
     * Network when the name or address changes.
     */
    @Throws(AsaneeException::class)
    public override fun `updatePocket`(`pocketId`: kotlin.String, `draft`: PocketDraft): Pocket
    
    /**
     * Network. Returns a ready ticket.
     */
    @Throws(AsaneeException::class)
    public override fun `useToken`(`server`: kotlin.String, `token`: kotlin.String): kotlin.String
    

    public companion object {
        
        @Throws(AsaneeException::class)
        public fun `open`(`dbPath`: kotlin.String, `secrets`: SecretStore): Asanee
        
    }
    
}




/**
 * Implemented on the platform side with the Keychain or the Keystore. Holds every credential;
 * none is ever written to the database.
 */
public interface SecretStore {
    
    public fun `put`(`key`: kotlin.String, `value`: kotlin.String)
    
    public fun `get`(`key`: kotlin.String): kotlin.String?
    
    public fun `remove`(`key`: kotlin.String)
    
    public companion object
}


/**
 * Implemented on the platform side with the Keychain or the Keystore. Holds every credential;
 * none is ever written to the database.
 */
public expect open class SecretStoreImpl: Disposable, SecretStore {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    public constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    public override fun `put`(`key`: kotlin.String, `value`: kotlin.String)
    
    public override fun `get`(`key`: kotlin.String): kotlin.String?
    
    public override fun `remove`(`key`: kotlin.String)
    

    
    public companion object
}





public data class Account (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `backend`: Backend, 
    /**
     * The LNbits host or the NWC relay host.
     */
    var `host`: kotlin.String, 
    /**
     * The last known total.
     */
    var `total`: kotlin.Long, 
    var `active`: kotlin.Boolean
) {
    public companion object
}




public data class History (
    /**
     * Newest first, in Bangkok time months.
     */
    var `txs`: List<Tx>, 
    /**
     * Sums over the pocket filter, ignoring the kind filter. Moves count in neither.
     */
    var `moneyIn`: kotlin.Long, 
    var `moneyOut`: kotlin.Long, 
    var `hasOlder`: kotlin.Boolean, 
    var `hasNewer`: kotlin.Boolean
) {
    public companion object
}




public data class HistoryFilter (
    var `year`: kotlin.Int, 
    var `month`: kotlin.UInt, 
    var `pocket`: kotlin.String?, 
    var `kind`: TxKind?
) {
    public companion object
}



/**
 * `main` becomes the account's loose money. `others` may each become a pocket.
 */

public data class ImportPreview (
    var `main`: ImportWallet, 
    var `others`: List<ImportWallet>
) {
    public companion object
}




public data class ImportWallet (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `balance`: kotlin.Long
) {
    public companion object
}



/**
 * Money that came in. `pocket` is its name, or null for the loose money.
 */

public data class Income (
    var `pocket`: kotlin.String?, 
    var `amount`: kotlin.Long
) {
    public companion object
}




public data class Invoice (
    var `bolt11`: kotlin.String, 
    var `paymentHash`: kotlin.String, 
    var `amount`: kotlin.Long, 
    var `expiresAt`: kotlin.Long
) {
    public companion object
}



/**
 * What a scan or a paste turned out to be. `ticket` names it in `quote` and `pay`.
 */

public data class Payee (
    var `ticket`: kotlin.String, 
    var `kind`: PayeeKind, 
    var `name`: kotlin.String, 
    var `note`: kotlin.String?, 
    /**
     * Set when the invoice fixes the amount.
     */
    var `fixedAmount`: kotlin.Long?, 
    var `min`: kotlin.Long, 
    var `max`: kotlin.Long
) {
    public companion object
}




public data class Payment (
    var `txId`: kotlin.String, 
    var `outcome`: PayOutcome
) {
    public companion object
}




public data class Pocket (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `balance`: kotlin.Long, 
    /**
     * 0 when no goal is set.
     */
    var `goal`: kotlin.Long, 
    /**
     * An icon key from the design: bag, case, home, brolly, gift, cup, heart, book, car, leaf, phone, bowl.
     */
    var `icon`: kotlin.String, 
    /**
     * Index into the design's eight pocket colours.
     */
    var `color`: kotlin.UInt, 
    /**
     * `trip@example.com`. Always `None` on an NWC account.
     */
    var `address`: kotlin.String?
) {
    public companion object
}




public data class PocketDraft (
    var `name`: kotlin.String, 
    var `goal`: kotlin.Long, 
    var `icon`: kotlin.String, 
    var `color`: kotlin.UInt, 
    /**
     * The part before `@`. `None` removes or skips the address. Must be `None` on an NWC account.
     */
    var `addressName`: kotlin.String?
) {
    public companion object
}




public data class Prefs (
    var `lockOnOpen`: kotlin.Boolean, 
    var `askBeforePay`: kotlin.Boolean, 
    var `hideOnOpen`: kotlin.Boolean, 
    var `bahtFirst`: kotlin.Boolean, 
    var `notify`: kotlin.Boolean, 
    var `theme`: Theme, 
    var `language`: Language
) {
    public companion object
}



/**
 * `size * size` modules, row by row, without a quiet zone.
 */

public data class Qr (
    var `size`: kotlin.UInt, 
    var `dark`: List<kotlin.Boolean>
) {
    public companion object
}




public data class Quote (
    var `amount`: kotlin.Long, 
    var `maxFee`: kotlin.Long, 
    /**
     * 0 when the pocket covers the amount and the fee.
     */
    var `shortBy`: kotlin.Long, 
    var `leftAfter`: kotlin.Long, 
    /**
     * Another payment for the same amount to the same payee is still being checked.
     */
    var `twinChecking`: kotlin.Boolean
) {
    public companion object
}



/**
 * `loose` plus every pocket's balance always equals `total`.
 */

public data class Snapshot (
    var `account`: Account, 
    /**
     * The domain after `@` for new addresses. `None`: this account has no Lightning addresses.
     */
    var `addressDomain`: kotlin.String?, 
    var `total`: kotlin.Long, 
    var `loose`: kotlin.Long, 
    var `pockets`: List<Pocket>, 
    /**
     * Payments whose outcome is unknown.
     */
    var `checking`: List<Tx>, 
    /**
     * Unix seconds of the last successful refresh; `None` before the first.
     */
    var `refreshedAt`: kotlin.Long?, 
    var `sessionExpired`: kotlin.Boolean
) {
    public companion object
}




public data class Tx (
    var `id`: kotlin.String, 
    var `kind`: TxKind, 
    var `state`: TxState, 
    /**
     * The pocket the money left or arrived in, or the source of a move.
     */
    var `pocket`: kotlin.String, 
    /**
     * The destination of a move.
     */
    var `toPocket`: kotlin.String?, 
    var `title`: kotlin.String, 
    var `amount`: kotlin.Long, 
    var `fee`: kotlin.Long, 
    /**
     * Unix seconds.
     */
    var `at`: kotlin.Long
) {
    public companion object
}






public enum class AddressCheck {
    
    FREE,
    TAKEN,
    /**
     * Characters the server would refuse.
     */
    INVALID,
    /**
     * The server did not answer.
     */
    UNKNOWN;
    public companion object
}







public sealed class AsaneeException: kotlin.Exception() {
    
    public class Unreachable(
        public val `host`: kotlin.String,
    ) : AsaneeException() {
        override val message: String
            get() = "host=${ `host` }"
    }
    
    public class WrongPassword(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class WrongCode(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    /**
     * The login took too long between the password and the code: start again from the password.
     */
    public class CodeExpired(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    /**
     * The server demands 2FA and this account has not set it up. The user does that on the LNbits site.
     */
    public class TwoFactorNotSetUp(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class TokenRefused(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class BadConnectionLink(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    /**
     * The stored credential no longer works: the user must connect this account again.
     */
    public class SessionExpired(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class AddressTaken(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class Insufficient(
        public val `shortBy`: kotlin.Long,
    ) : AsaneeException() {
        override val message: String
            get() = "shortBy=${ `shortBy` }"
    }
    
    public class OutOfRange(
        public val `min`: kotlin.Long,
        public val `max`: kotlin.Long,
    ) : AsaneeException() {
        override val message: String
            get() = "min=${ `min` }, max=${ `max` }"
    }
    
    public class NotPayable(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class InvoiceExpired(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    /**
     * Refused because a payment to the same invoice is unresolved or already settled.
     */
    public class AlreadyPaid(
    ) : AsaneeException() {
        override val message: String
            get() = ""
    }
    
    public class Unsupported(
        public val `reason`: kotlin.String,
    ) : AsaneeException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class Service(
        public val `reason`: kotlin.String,
    ) : AsaneeException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    /**
     * What the payee's server said. Not the user's own service, so it must not be shown as that.
     */
    public class Payee(
        public val `reason`: kotlin.String,
    ) : AsaneeException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    /**
     * Another server claims an account that is already here. It has to be disconnected first.
     */
    public class ConnectedElsewhere(
        public val `host`: kotlin.String,
    ) : AsaneeException() {
        override val message: String
            get() = "host=${ `host` }"
    }
    
    /**
     * The pocket has an invoice that can still be paid until this Unix time.
     */
    public class AwaitingPayment(
        public val `until`: kotlin.Long,
    ) : AsaneeException() {
        override val message: String
            get() = "until=${ `until` }"
    }
    
    public class Database(
        public val `reason`: kotlin.String,
    ) : AsaneeException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
}






public enum class Backend {
    
    LNBITS,
    NWC;
    public companion object
}








public enum class Language {
    
    /**
     * Thai on a Thai phone, English on any other.
     */
    SYSTEM,
    THAI,
    ENGLISH;
    public companion object
}






/**
 * A login in progress. `ticket` names it in the calls that follow; it lives in memory only.
 */

public sealed class LoginStep {
    
    public data class NeedsCode(
        val `ticket`: kotlin.String,
    ) : LoginStep() {
    }
    
    public data class Ready(
        val `ticket`: kotlin.String,
    ) : LoginStep() {
    }
    
}







public sealed class PayOutcome {
    
    public data class Paid(
        val `fee`: kotlin.Long,
    ) : PayOutcome() {
    }
    
    /**
     * Certain: no money left the pocket.
     */
    public data class Failed(
        val `reason`: kotlin.String,
    ) : PayOutcome() {
    }
    
    /**
     * Not known yet. Never offer to pay again from this state.
     */
    
    public object Checking : PayOutcome() 
    
    
}








public enum class PayeeKind {
    
    INVOICE,
    ADDRESS,
    LNURL;
    public companion object
}








public enum class Theme {
    
    /**
     * The phone's own.
     */
    SYSTEM,
    LIGHT,
    DARK;
    public companion object
}








public enum class TxKind {
    
    IN,
    OUT,
    MOVE;
    public companion object
}








public enum class TxState {
    
    SETTLED,
    /**
     * Sent, and the outcome is not known yet. The money stays reserved.
     */
    CHECKING;
    public companion object
}



























/**
 * The pocket id of money that is in the account but in no pocket.
 */
public expect fun `looseId`(): kotlin.String

public expect fun `qr`(`text`: kotlin.String): Qr?

