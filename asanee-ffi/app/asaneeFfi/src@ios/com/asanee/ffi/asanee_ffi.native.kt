

@file:Suppress("RemoveRedundantBackticks")
@file:OptIn(ExperimentalForeignApi::class)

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

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CValue
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.useContents
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cValue
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.usePinned
import kotlin.experimental.ExperimentalNativeApi
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.value
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.write
import kotlin.coroutines.resume
import platform.posix.memcpy
import kotlin.native.ref.createCleaner
import kotlinx.atomicfu.AtomicBoolean
import kotlinx.atomicfu.atomic
import kotlinx.cinterop.invoke


internal typealias Pointer = CPointer<out kotlinx.cinterop.CPointed>
internal val NullPointer: Pointer? = null
internal fun Pointer.toLong(): Long = rawValue.toLong()
internal fun kotlin.Long.toPointer(): Pointer = requireNotNull(this.toCPointer())


public class ByteBuffer(
    internal val pointer: CPointer<kotlinx.cinterop.ByteVar>,
    internal val capacity: Int,
    internal var position: Int = 0,
) {
    public fun position(): Int = position

    public fun hasRemaining(): Boolean = capacity != position

    private fun checkRemaining(bytes: Int) {
        val remaining = capacity - position
        require(bytes <= remaining) { 
            "buffer is exhausted: required: $bytes, remaining: $remaining, capacity: $capacity, position: $position" 
        }
    }

    public fun get(): Byte {
        checkRemaining(1)
        return pointer[position++]
    }

    public fun get(bytesToRead: Int): ByteArray {
        checkRemaining(bytesToRead)
        val result = ByteArray(bytesToRead)
        if (result.isNotEmpty()) {
            result.usePinned { pinned ->
                memcpy(pinned.addressOf(0), pointer + position, bytesToRead.convert())
            }
            position += bytesToRead
        }
        return result
    }

    public fun getShort(): Short {
        checkRemaining(2)
        return (((pointer[position++].toInt() and 0xff) shl 8)
                or (pointer[position++].toInt() and 0xff)).toShort()
    }

    public fun getInt(): Int {
        checkRemaining(4)
        return (((pointer[position++].toInt() and 0xff) shl 24)
                or ((pointer[position++].toInt() and 0xff) shl 16)
                or ((pointer[position++].toInt() and 0xff) shl 8)
                or (pointer[position++].toInt() and 0xff))
    }

    public fun getLong(): Long {
        checkRemaining(8)
        return (((pointer[position++].toLong() and 0xffL) shl 56)
                or ((pointer[position++].toLong() and 0xffL) shl 48)
                or ((pointer[position++].toLong() and 0xffL) shl 40)
                or ((pointer[position++].toLong() and 0xffL) shl 32)
                or ((pointer[position++].toLong() and 0xffL) shl 24)
                or ((pointer[position++].toLong() and 0xffL) shl 16)
                or ((pointer[position++].toLong() and 0xffL) shl 8)
                or (pointer[position++].toLong() and 0xffL))
    }

    public fun getFloat(): Float = Float.fromBits(getInt())

    public fun getDouble(): Double = Double.fromBits(getLong())

    public fun put(value: Byte) {
        checkRemaining(1)
        pointer[position++] = value
    }

    public fun put(src: ByteArray) {
        checkRemaining(src.size)
        if (src.isNotEmpty()) {
            src.usePinned { pinned ->
                memcpy(pointer + position, pinned.addressOf(0), src.size.convert())
            }
            position += src.size
        }
    }

    public fun putShort(value: Short) {
        checkRemaining(2)
        pointer[position++] = (value.toInt() ushr 8 and 0xff).toByte()
        pointer[position++] = (value.toInt() and 0xff).toByte()
    }

    public fun putInt(value: Int) {
        checkRemaining(4)
        pointer[position++] = (value ushr 24 and 0xff).toByte()
        pointer[position++] = (value ushr 16 and 0xff).toByte()
        pointer[position++] = (value ushr 8 and 0xff).toByte()
        pointer[position++] = (value and 0xff).toByte()
    }

    public fun putLong(value: Long) {
        checkRemaining(8)
        pointer[position++] = (value ushr 56 and 0xffL).toByte()
        pointer[position++] = (value ushr 48 and 0xffL).toByte()
        pointer[position++] = (value ushr 40 and 0xffL).toByte()
        pointer[position++] = (value ushr 32 and 0xffL).toByte()
        pointer[position++] = (value ushr 24 and 0xffL).toByte()
        pointer[position++] = (value ushr 16 and 0xffL).toByte()
        pointer[position++] = (value ushr 8 and 0xffL).toByte()
        pointer[position++] = (value and 0xffL).toByte()
    }

    public fun putFloat(value: Float): Unit = putInt(value.toRawBits())

    public fun putDouble(value: Double): Unit = putLong(value.toRawBits())
}
public fun RustBuffer.setValue(array: RustBufferByValue) {
    this.data = array.data
    this.len = array.len
    this.capacity = array.capacity
}

internal object RustBufferHelper {
    internal fun allocValue(size: ULong = 0UL): RustBufferByValue = uniffiRustCall { status ->
        // Note: need to convert the size to a `Long` value to make this work with JVM.
        UniffiLib.ffi_asanee_ffi_rustbuffer_alloc(size.toLong(), status)
    }.also {
        if(it.data == null) {
            throw RuntimeException("RustBuffer.alloc() returned null data pointer (size=${size})")
        }
    }

    internal fun free(buf: RustBufferByValue) = uniffiRustCall { status ->
        UniffiLib.ffi_asanee_ffi_rustbuffer_free(buf, status)
    }
}

public typealias RustBuffer = CPointer<asanee_ffi.cinterop.RustBuffer>

public var RustBuffer.capacity: Long
    get() = pointed.capacity
    set(value) { pointed.capacity = value }
public var RustBuffer.len: Long
    get() = pointed.len
    set(value) { pointed.len = value }
public var RustBuffer.data: Pointer?
    get() = pointed.data
    set(value) { pointed.data = value?.reinterpret() }
public fun RustBuffer.asByteBuffer(): ByteBuffer? {
    require(pointed.len <= Int.MAX_VALUE) {
        val length = pointed.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(
        pointed.data?.reinterpret<kotlinx.cinterop.ByteVar>() ?: return null,
        pointed.len.toInt(),
    )
}

public typealias RustBufferByValue = CValue<asanee_ffi.cinterop.RustBuffer>
public fun RustBufferByValue(
    capacity: Long,
    len: Long,
    data: Pointer?,
): RustBufferByValue {
    return cValue<asanee_ffi.cinterop.RustBuffer> {
        this.capacity = capacity
        this.len = len
        this.data = data?.reinterpret()
    }
}
public val RustBufferByValue.capacity: Long
    get() = useContents { capacity }
public val RustBufferByValue.len: Long
    get() = useContents { len }
public val RustBufferByValue.data: Pointer?
    get() = useContents { data }
public fun RustBufferByValue.asByteBuffer(): ByteBuffer? {
    require(len <= Int.MAX_VALUE) {
        val length = len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(
        data?.reinterpret<kotlinx.cinterop.ByteVar>() ?: return null,
        len.toInt(),
    )
}

internal typealias ForeignBytes = CPointer<asanee_ffi.cinterop.ForeignBytes>
internal var ForeignBytes.len: Int
    get() = pointed.len
    set(value) { pointed.len = value }
internal var ForeignBytes.data: Pointer?
    get() = pointed.data
    set(value) { pointed.data = value?.reinterpret() }

internal typealias ForeignBytesByValue = CValue<asanee_ffi.cinterop.ForeignBytes>
internal val ForeignBytesByValue.len: Int
    get() = useContents { len }
internal val ForeignBytesByValue.data: Pointer?
    get() = useContents { data }

public interface FfiConverter<KotlinType, FfiType> {
    // Convert an FFI type to a Kotlin type
    public fun lift(value: FfiType): KotlinType

    // Convert an Kotlin type to an FFI type
    public fun lower(value: KotlinType): FfiType

    // Read a Kotlin type from a `ByteBuffer`
    public fun read(buf: ByteBuffer): KotlinType

    // Calculate bytes to allocate when creating a `RustBuffer`
    //
    // This must return at least as many bytes as the write() function will
    // write. It can return more bytes than needed, for example when writing
    // Strings we can't know the exact bytes needed until we the UTF-8
    // encoding, so we pessimistically allocate the largest size possible (3
    // bytes per codepoint).  Allocating extra bytes is not really a big deal
    // because the `RustBuffer` is short-lived.
    public fun allocationSize(value: KotlinType): ULong

    // Write a Kotlin type to a `ByteBuffer`
    public fun write(value: KotlinType, buf: ByteBuffer)

    // Lower a value into a `RustBuffer`
    //
    // This method lowers a value into a `RustBuffer` rather than the normal
    // FfiType.  It's used by the callback interface code.  Callback interface
    // returns are always serialized into a `RustBuffer` regardless of their
    // normal FFI type.
    public fun lowerIntoRustBuffer(value: KotlinType): RustBufferByValue {
        val rbuf = RustBufferHelper.allocValue(allocationSize(value))
        val bbuf = rbuf.asByteBuffer()!!
        write(value, bbuf)
        return RustBufferByValue(
            capacity = rbuf.capacity,
            len = bbuf.position().toLong(),
            data = rbuf.data,
        )
    }

    // Lift a value from a `RustBuffer`.
    //
    // This here mostly because of the symmetry with `lowerIntoRustBuffer()`.
    // It's currently only used by the `FfiConverterRustBuffer` class below.
    public fun liftFromRustBuffer(rbuf: RustBufferByValue): KotlinType {
        val byteBuf = rbuf.asByteBuffer()!!
        try {
           val item = read(byteBuf)
           if (byteBuf.hasRemaining()) {
               throw RuntimeException("junk remaining in buffer after lifting, something is very wrong!!")
           }
           return item
        } finally {
            RustBufferHelper.free(rbuf)
        }
    }
}

// FfiConverter that uses `RustBuffer` as the FfiType
public interface FfiConverterRustBuffer<KotlinType>: FfiConverter<KotlinType, RustBufferByValue> {
    override fun lift(value: RustBufferByValue): KotlinType = liftFromRustBuffer(value)
    override fun lower(value: KotlinType): RustBufferByValue = lowerIntoRustBuffer(value)
}

internal const val UNIFFI_CALL_SUCCESS = 0.toByte()
internal const val UNIFFI_CALL_ERROR = 1.toByte()
internal const val UNIFFI_CALL_UNEXPECTED_ERROR = 2.toByte()

// Default Implementations
internal fun UniffiRustCallStatus.isSuccess(): Boolean
    = code == UNIFFI_CALL_SUCCESS

internal fun UniffiRustCallStatus.isError(): Boolean
    = code == UNIFFI_CALL_ERROR

internal fun UniffiRustCallStatus.isPanic(): Boolean
    = code == UNIFFI_CALL_UNEXPECTED_ERROR

internal fun UniffiRustCallStatusByValue.isSuccess(): Boolean
    = code == UNIFFI_CALL_SUCCESS

internal fun UniffiRustCallStatusByValue.isError(): Boolean
    = code == UNIFFI_CALL_ERROR

internal fun UniffiRustCallStatusByValue.isPanic(): Boolean
    = code == UNIFFI_CALL_UNEXPECTED_ERROR

// Each top-level error class has a companion object that can lift the error from the call status's rust buffer
public interface UniffiRustCallStatusErrorHandler<E> {
    public fun lift(errorBuf: RustBufferByValue): E
}

// Helpers for calling Rust
// In practice we usually need to be synchronized to call this safely, so it doesn't
// synchronize itself

// Call a rust function that returns a Result<>.  Pass in the Error class companion that corresponds to the Err
internal inline fun <U, E: kotlin.Exception> uniffiRustCallWithError(errorHandler: UniffiRustCallStatusErrorHandler<E>, crossinline callback: (UniffiRustCallStatus) -> U): U {
    return UniffiRustCallStatusHelper.withReference() { status ->
        val returnValue = callback(status)
        uniffiCheckCallStatus(errorHandler, status)
        returnValue
    }
}

// Check `status` and throw an error if the call wasn't successful
internal fun<E: kotlin.Exception> uniffiCheckCallStatus(errorHandler: UniffiRustCallStatusErrorHandler<E>, status: UniffiRustCallStatus) {
    if (status.isSuccess()) {
        return
    } else if (status.isError()) {
        throw errorHandler.lift(status.errorBuf)
    } else if (status.isPanic()) {
        // when the rust code sees a panic, it tries to construct a rustbuffer
        // with the message.  but if that code panics, then it just sends back
        // an empty buffer.
        if (status.errorBuf.len > 0) {
            throw InternalException(FfiConverterString.lift(status.errorBuf))
        } else {
            throw InternalException("Rust panic")
        }
    } else {
        throw InternalException("Unknown rust call status: $status.code")
    }
}

// UniffiRustCallStatusErrorHandler implementation for times when we don't expect a CALL_ERROR
public object UniffiNullRustCallStatusErrorHandler: UniffiRustCallStatusErrorHandler<InternalException> {
    override fun lift(errorBuf: RustBufferByValue): InternalException {
        RustBufferHelper.free(errorBuf)
        return InternalException("Unexpected CALL_ERROR")
    }
}

// Call a rust function that returns a plain value
internal inline fun <U> uniffiRustCall(crossinline callback: (UniffiRustCallStatus) -> U): U {
    return uniffiRustCallWithError(UniffiNullRustCallStatusErrorHandler, callback)
}

internal inline fun<T> uniffiTraitInterfaceCall(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Exception) {
        callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
        callStatus.errorBuf = FfiConverterString.lower(e.toString())
    }
}

internal inline fun<T, reified E: Throwable> uniffiTraitInterfaceCallWithError(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
    lowerError: (E) -> RustBufferByValue
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Exception) {
        if (e is E) {
            callStatus.code = UNIFFI_CALL_ERROR
            callStatus.errorBuf = lowerError(e)
        } else {
            callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
            callStatus.errorBuf = FfiConverterString.lower(e.toString())
        }
    }
}

internal typealias UniffiRustCallStatus = CPointer<asanee_ffi.cinterop.UniffiRustCallStatus>
internal var UniffiRustCallStatus.code: Byte
    get() = pointed.code
    set(value) { pointed.code = value }
internal var UniffiRustCallStatus.errorBuf: RustBufferByValue
    get() = pointed.errorBuf.readValue()
    set(value) { value.place(pointed.errorBuf.ptr) }

internal typealias UniffiRustCallStatusByValue = CValue<asanee_ffi.cinterop.UniffiRustCallStatus>
internal fun UniffiRustCallStatusByValue(
    code: Byte,
    errorBuf: RustBufferByValue
): UniffiRustCallStatusByValue {
    return cValue<asanee_ffi.cinterop.UniffiRustCallStatus> {
        this.code = code
        errorBuf.write(this.errorBuf.rawPtr)
    }
}
internal val UniffiRustCallStatusByValue.code: Byte
    get() = useContents { code }
internal val UniffiRustCallStatusByValue.errorBuf: RustBufferByValue
    get() = useContents { errorBuf.readValue() }

internal object UniffiRustCallStatusHelper {
    fun allocValue() = cValue<asanee_ffi.cinterop.UniffiRustCallStatus>()
    fun <U> withReference(
        block: (UniffiRustCallStatus) -> U
    ): U {
        return memScoped {
            val status = alloc<asanee_ffi.cinterop.UniffiRustCallStatus>()
            block(status.ptr)
        }
    }
}

internal class UniffiHandleMap<T: Any> {
    private val mapLock = kotlinx.atomicfu.locks.ReentrantLock()
    private val map = HashMap<Long, T>()

    // We'll start at 1L to prevent "Null Pointers" in native's `interpretCPointer`
    private val counter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    internal val size: Int
        get() = map.size

    // Insert a new object into the handle map and get a handle for it
    internal fun insert(obj: T): Long {
        val handle = counter.getAndAdd(1)
        syncAccess { map.put(handle, obj) }
        return handle
    }

    // Get an object from the handle map
    internal fun get(handle: Long): T {
        return syncAccess { map.get(handle) } ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    // Remove an entry from the handlemap and get the Kotlin object back
    internal fun remove(handle: Long): T {
        return syncAccess { map.remove(handle) } ?: throw InternalException("UniffiHandleMap.remove: Invalid handle")
    }

    internal fun <T> syncAccess(block: () -> T): T {
        mapLock.lock()
        try {
            return block()
        } finally {
            mapLock.unlock()
        }
    }
}

internal typealias ByteByReference = CPointer<ByteVar>
internal fun ByteByReference.setValue(value: Byte) {
    this.pointed.value = value
}
internal fun ByteByReference.getValue() : Byte {
    return this.pointed.value
}

internal typealias DoubleByReference = CPointer<DoubleVar>
internal fun DoubleByReference.setValue(value: Double) {
    this.pointed.value = value
}
internal fun DoubleByReference.getValue() : Double {
    return this.pointed.value
}

internal typealias FloatByReference = CPointer<FloatVar>
internal fun FloatByReference.setValue(value: Float) {
    this.pointed.value = value
}
internal fun FloatByReference.getValue() : Float {
    return this.pointed.value
}

internal typealias IntByReference = CPointer<IntVar>
internal fun IntByReference.setValue(value: Int) {
    this.pointed.value = value
}
internal fun IntByReference.getValue() : Int {
    return this.pointed.value
}

internal typealias LongByReference = CPointer<LongVar>
internal fun LongByReference.setValue(value: Long) {
    this.pointed.value = value
}
internal fun LongByReference.getValue() : Long {
    return this.pointed.value
}

internal typealias PointerByReference = CPointer<COpaquePointerVar>
internal fun PointerByReference.setValue(value: Pointer?) {
    this.pointed.value = value
}
internal fun PointerByReference.getValue(): Pointer? {
    return this.pointed.value
}

internal typealias ShortByReference = CPointer<ShortVar>
internal fun ShortByReference.setValue(value: Short) {
    this.pointed.value = value
}
internal fun ShortByReference.getValue(): Short {
    return this.pointed.value
}

// Contains loading, initialization code,
// and the FFI Function declarations.

internal typealias UniffiRustFutureContinuationCallback = asanee_ffi.cinterop.UniffiRustFutureContinuationCallback
internal typealias UniffiForeignFutureFree = asanee_ffi.cinterop.UniffiForeignFutureFree
internal typealias UniffiCallbackInterfaceFree = asanee_ffi.cinterop.UniffiCallbackInterfaceFree
internal typealias UniffiForeignFuture = CPointer<asanee_ffi.cinterop.UniffiForeignFuture>

internal var UniffiForeignFuture.`handle`: Long
    get() = pointed.`handle`
    set(value) {
        pointed.`handle` = value
    }

internal var UniffiForeignFuture.`free`: UniffiForeignFutureFree?
    get() = pointed.`free`
    set(value) {
        pointed.`free` = value
    }


internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFuture) {
    `handle` = other.`handle`
    `free` = other.`free`
}
internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFutureUniffiByValue) {
    `handle` = other.`handle`
    `free` = other.`free`
}

internal typealias UniffiForeignFutureUniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFuture>
internal fun UniffiForeignFutureUniffiByValue(
    `handle`: Long,
    `free`: UniffiForeignFutureFree?,
): UniffiForeignFutureUniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFuture> {
        this.`handle` = `handle`
        this.`free` = `free`
    }
}


internal val UniffiForeignFutureUniffiByValue.`handle`: Long
    get() = useContents { `handle` }

internal val UniffiForeignFutureUniffiByValue.`free`: UniffiForeignFutureFree?
    get() = useContents { `free` }

internal typealias UniffiForeignFutureStructU8 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructU8>

internal var UniffiForeignFutureStructU8.`returnValue`: Byte
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU8.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU8UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructU8>
internal fun UniffiForeignFutureStructU8UniffiByValue(
    `returnValue`: Byte,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU8UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructU8> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU8UniffiByValue.`returnValue`: Byte
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU8UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU8 = asanee_ffi.cinterop.UniffiForeignFutureCompleteU8
internal typealias UniffiForeignFutureStructI8 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructI8>

internal var UniffiForeignFutureStructI8.`returnValue`: Byte
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI8.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI8UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructI8>
internal fun UniffiForeignFutureStructI8UniffiByValue(
    `returnValue`: Byte,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI8UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructI8> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI8UniffiByValue.`returnValue`: Byte
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI8UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI8 = asanee_ffi.cinterop.UniffiForeignFutureCompleteI8
internal typealias UniffiForeignFutureStructU16 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructU16>

internal var UniffiForeignFutureStructU16.`returnValue`: Short
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU16.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU16UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructU16>
internal fun UniffiForeignFutureStructU16UniffiByValue(
    `returnValue`: Short,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU16UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructU16> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU16UniffiByValue.`returnValue`: Short
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU16UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU16 = asanee_ffi.cinterop.UniffiForeignFutureCompleteU16
internal typealias UniffiForeignFutureStructI16 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructI16>

internal var UniffiForeignFutureStructI16.`returnValue`: Short
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI16.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI16UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructI16>
internal fun UniffiForeignFutureStructI16UniffiByValue(
    `returnValue`: Short,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI16UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructI16> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI16UniffiByValue.`returnValue`: Short
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI16UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI16 = asanee_ffi.cinterop.UniffiForeignFutureCompleteI16
internal typealias UniffiForeignFutureStructU32 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructU32>

internal var UniffiForeignFutureStructU32.`returnValue`: Int
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU32.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU32UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructU32>
internal fun UniffiForeignFutureStructU32UniffiByValue(
    `returnValue`: Int,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU32UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructU32> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU32UniffiByValue.`returnValue`: Int
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU32UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU32 = asanee_ffi.cinterop.UniffiForeignFutureCompleteU32
internal typealias UniffiForeignFutureStructI32 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructI32>

internal var UniffiForeignFutureStructI32.`returnValue`: Int
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI32.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI32UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructI32>
internal fun UniffiForeignFutureStructI32UniffiByValue(
    `returnValue`: Int,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI32UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructI32> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI32UniffiByValue.`returnValue`: Int
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI32UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI32 = asanee_ffi.cinterop.UniffiForeignFutureCompleteI32
internal typealias UniffiForeignFutureStructU64 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructU64>

internal var UniffiForeignFutureStructU64.`returnValue`: Long
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU64.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU64UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructU64>
internal fun UniffiForeignFutureStructU64UniffiByValue(
    `returnValue`: Long,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU64UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructU64> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU64UniffiByValue.`returnValue`: Long
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU64UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU64 = asanee_ffi.cinterop.UniffiForeignFutureCompleteU64
internal typealias UniffiForeignFutureStructI64 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructI64>

internal var UniffiForeignFutureStructI64.`returnValue`: Long
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI64.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI64UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructI64>
internal fun UniffiForeignFutureStructI64UniffiByValue(
    `returnValue`: Long,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI64UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructI64> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI64UniffiByValue.`returnValue`: Long
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI64UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI64 = asanee_ffi.cinterop.UniffiForeignFutureCompleteI64
internal typealias UniffiForeignFutureStructF32 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructF32>

internal var UniffiForeignFutureStructF32.`returnValue`: Float
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructF32.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF32UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructF32>
internal fun UniffiForeignFutureStructF32UniffiByValue(
    `returnValue`: Float,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructF32UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructF32> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructF32UniffiByValue.`returnValue`: Float
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructF32UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteF32 = asanee_ffi.cinterop.UniffiForeignFutureCompleteF32
internal typealias UniffiForeignFutureStructF64 = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructF64>

internal var UniffiForeignFutureStructF64.`returnValue`: Double
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructF64.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF64UniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructF64>
internal fun UniffiForeignFutureStructF64UniffiByValue(
    `returnValue`: Double,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructF64UniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructF64> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructF64UniffiByValue.`returnValue`: Double
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructF64UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteF64 = asanee_ffi.cinterop.UniffiForeignFutureCompleteF64
internal typealias UniffiForeignFutureStructPointer = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructPointer>

internal var UniffiForeignFutureStructPointer.`returnValue`: Pointer?
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructPointer.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointerUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructPointerUniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructPointer>
internal fun UniffiForeignFutureStructPointerUniffiByValue(
    `returnValue`: Pointer?,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructPointerUniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructPointer> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructPointerUniffiByValue.`returnValue`: Pointer?
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructPointerUniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompletePointer = asanee_ffi.cinterop.UniffiForeignFutureCompletePointer
internal typealias UniffiForeignFutureStructRustBuffer = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructRustBuffer>

internal var UniffiForeignFutureStructRustBuffer.`returnValue`: RustBufferByValue
    get() = pointed.`returnValue`.readValue()
    set(value) {
        value.write(pointed.`returnValue`.rawPtr)
    }

internal var UniffiForeignFutureStructRustBuffer.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBuffer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBufferUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructRustBufferUniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructRustBuffer>
internal fun UniffiForeignFutureStructRustBufferUniffiByValue(
    `returnValue`: RustBufferByValue,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructRustBufferUniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructRustBuffer> {
        `returnValue`.write(this.`returnValue`.rawPtr)
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructRustBufferUniffiByValue.`returnValue`: RustBufferByValue
    get() = useContents { `returnValue`.readValue() }

internal val UniffiForeignFutureStructRustBufferUniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteRustBuffer = asanee_ffi.cinterop.UniffiForeignFutureCompleteRustBuffer
internal typealias UniffiForeignFutureStructVoid = CPointer<asanee_ffi.cinterop.UniffiForeignFutureStructVoid>

internal var UniffiForeignFutureStructVoid.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoid) {
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoidUniffiByValue) {
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructVoidUniffiByValue = CValue<asanee_ffi.cinterop.UniffiForeignFutureStructVoid>
internal fun UniffiForeignFutureStructVoidUniffiByValue(
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructVoidUniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiForeignFutureStructVoid> {
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructVoidUniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteVoid = asanee_ffi.cinterop.UniffiForeignFutureCompleteVoid
internal typealias UniffiCallbackInterfaceSecretStoreMethod0 = asanee_ffi.cinterop.UniffiCallbackInterfaceSecretStoreMethod0
internal typealias UniffiCallbackInterfaceSecretStoreMethod1 = asanee_ffi.cinterop.UniffiCallbackInterfaceSecretStoreMethod1
internal typealias UniffiCallbackInterfaceSecretStoreMethod2 = asanee_ffi.cinterop.UniffiCallbackInterfaceSecretStoreMethod2
internal typealias UniffiVTableCallbackInterfaceSecretStore = CPointer<asanee_ffi.cinterop.UniffiVTableCallbackInterfaceSecretStore>

internal var UniffiVTableCallbackInterfaceSecretStore.`put`: UniffiCallbackInterfaceSecretStoreMethod0?
    get() = pointed.`put`
    set(value) {
        pointed.`put` = value
    }

internal var UniffiVTableCallbackInterfaceSecretStore.`get`: UniffiCallbackInterfaceSecretStoreMethod1?
    get() = pointed.`get`
    set(value) {
        pointed.`get` = value
    }

internal var UniffiVTableCallbackInterfaceSecretStore.`remove`: UniffiCallbackInterfaceSecretStoreMethod2?
    get() = pointed.`remove`
    set(value) {
        pointed.`remove` = value
    }

internal var UniffiVTableCallbackInterfaceSecretStore.`uniffiFree`: UniffiCallbackInterfaceFree?
    get() = pointed.`uniffiFree`
    set(value) {
        pointed.`uniffiFree` = value
    }


internal fun UniffiVTableCallbackInterfaceSecretStore.uniffiSetValue(other: UniffiVTableCallbackInterfaceSecretStore) {
    `put` = other.`put`
    `get` = other.`get`
    `remove` = other.`remove`
    `uniffiFree` = other.`uniffiFree`
}
internal fun UniffiVTableCallbackInterfaceSecretStore.uniffiSetValue(other: UniffiVTableCallbackInterfaceSecretStoreUniffiByValue) {
    `put` = other.`put`
    `get` = other.`get`
    `remove` = other.`remove`
    `uniffiFree` = other.`uniffiFree`
}

internal typealias UniffiVTableCallbackInterfaceSecretStoreUniffiByValue = CValue<asanee_ffi.cinterop.UniffiVTableCallbackInterfaceSecretStore>
internal fun UniffiVTableCallbackInterfaceSecretStoreUniffiByValue(
    `put`: UniffiCallbackInterfaceSecretStoreMethod0?,
    `get`: UniffiCallbackInterfaceSecretStoreMethod1?,
    `remove`: UniffiCallbackInterfaceSecretStoreMethod2?,
    `uniffiFree`: UniffiCallbackInterfaceFree?,
): UniffiVTableCallbackInterfaceSecretStoreUniffiByValue {
    return cValue<asanee_ffi.cinterop.UniffiVTableCallbackInterfaceSecretStore> {
        this.`put` = `put`
        this.`get` = `get`
        this.`remove` = `remove`
        this.`uniffiFree` = `uniffiFree`
    }
}


internal val UniffiVTableCallbackInterfaceSecretStoreUniffiByValue.`put`: UniffiCallbackInterfaceSecretStoreMethod0?
    get() = useContents { `put` }

internal val UniffiVTableCallbackInterfaceSecretStoreUniffiByValue.`get`: UniffiCallbackInterfaceSecretStoreMethod1?
    get() = useContents { `get` }

internal val UniffiVTableCallbackInterfaceSecretStoreUniffiByValue.`remove`: UniffiCallbackInterfaceSecretStoreMethod2?
    get() = useContents { `remove` }

internal val UniffiVTableCallbackInterfaceSecretStoreUniffiByValue.`uniffiFree`: UniffiCallbackInterfaceFree?
    get() = useContents { `uniffiFree` }














































































































































internal object UniffiLib {
    init {
            uniffiCallbackInterfaceSecretStore.register(this)
    }
    // The Cleaner for the whole library
    internal val CLEANER: UniffiCleaner by lazy {
        UniffiCleaner.create()
    }

    fun uniffi_asanee_ffi_fn_clone_asanee(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_clone_asanee(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_free_asanee(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_free_asanee(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_constructor_asanee_open(
        `dbPath`: RustBufferByValue,
        `secrets`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_constructor_asanee_open(
        `dbPath`,
        `secrets`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_accounts(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_accounts(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_activate(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_activate(
        `ptr`,
        `accountId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_address_qr_text(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_address_qr_text(
        `ptr`,
        `pocketId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_btc_thb(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_btc_thb(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_cancel_login(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_cancel_login(
        `ptr`,
        `ticket`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_check_address_name(
        `ptr`: Pointer?,
        `name`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_check_address_name(
        `ptr`,
        `name`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_check_server(
        `ptr`: Pointer?,
        `address`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_check_server(
        `ptr`,
        `address`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_connect_nwc(
        `ptr`: Pointer?,
        `link`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_connect_nwc(
        `ptr`,
        `link`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_create_pocket(
        `ptr`: Pointer?,
        `draft`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_create_pocket(
        `ptr`,
        `draft`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_delete_pocket(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_delete_pocket(
        `ptr`,
        `pocketId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_disconnect(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_disconnect(
        `ptr`,
        `accountId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_finish_import(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `walletIds`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_finish_import(
        `ptr`,
        `ticket`,
        `walletIds`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_history(
        `ptr`: Pointer?,
        `filter`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_history(
        `ptr`,
        `filter`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_import_preview(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_import_preview(
        `ptr`,
        `ticket`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_invoice_paid(
        `ptr`: Pointer?,
        `paymentHash`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_invoice_paid(
        `ptr`,
        `paymentHash`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_login(
        `ptr`: Pointer?,
        `server`: RustBufferByValue,
        `username`: RustBufferByValue,
        `password`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_login(
        `ptr`,
        `server`,
        `username`,
        `password`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_look_for_income(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_look_for_income(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_make_invoice(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        `amount`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_make_invoice(
        `ptr`,
        `pocketId`,
        `amount`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_move_sats(
        `ptr`: Pointer?,
        `from`: RustBufferByValue,
        `to`: RustBufferByValue,
        `amount`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_move_sats(
        `ptr`,
        `from`,
        `to`,
        `amount`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_note(
        `ptr`: Pointer?,
        `what`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_note(
        `ptr`,
        `what`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_pay(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `amount`: Long,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_pay(
        `ptr`,
        `ticket`,
        `amount`,
        `pocketId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_prefs(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_prefs(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_quote(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `amount`: Long,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_quote(
        `ptr`,
        `ticket`,
        `amount`,
        `pocketId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_read_payee(
        `ptr`: Pointer?,
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_read_payee(
        `ptr`,
        `text`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_recheck(
        `ptr`: Pointer?,
        `txId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_recheck(
        `ptr`,
        `txId`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_refresh(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_refresh(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_renew_nwc(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        `link`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_renew_nwc(
        `ptr`,
        `accountId`,
        `link`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_renew_session(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        `ticket`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_renew_session(
        `ptr`,
        `accountId`,
        `ticket`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_set_prefs(
        `ptr`: Pointer?,
        `prefs`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_set_prefs(
        `ptr`,
        `prefs`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_snapshot(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_snapshot(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_submit_code(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `code`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_submit_code(
        `ptr`,
        `ticket`,
        `code`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_update_pocket(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        `draft`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_update_pocket(
        `ptr`,
        `pocketId`,
        `draft`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_asanee_use_token(
        `ptr`: Pointer?,
        `server`: RustBufferByValue,
        `token`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_asanee_use_token(
        `ptr`,
        `server`,
        `token`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_clone_secretstore(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_clone_secretstore(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_free_secretstore(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_free_secretstore(
        `ptr`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_init_callback_vtable_secretstore(
        `vtable`: UniffiVTableCallbackInterfaceSecretStore,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_init_callback_vtable_secretstore(
        `vtable`,
    )
    fun uniffi_asanee_ffi_fn_method_secretstore_put(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        `value`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_secretstore_put(
        `ptr`,
        `key`,
        `value`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_secretstore_get(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_secretstore_get(
        `ptr`,
        `key`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_method_secretstore_remove(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_method_secretstore_remove(
        `ptr`,
        `key`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_func_loose_id(
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_func_loose_id(
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_fn_func_qr(
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.uniffi_asanee_ffi_fn_func_qr(
        `text`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rustbuffer_alloc(
        `size`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.ffi_asanee_ffi_rustbuffer_alloc(
        `size`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rustbuffer_from_bytes(
        `bytes`: ForeignBytesByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.ffi_asanee_ffi_rustbuffer_from_bytes(
        `bytes`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rustbuffer_free(
        `buf`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rustbuffer_free(
        `buf`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rustbuffer_reserve(
        `buf`: RustBufferByValue,
        `additional`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.ffi_asanee_ffi_rustbuffer_reserve(
        `buf`,
        `additional`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_u8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_u8(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_u8(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_u8(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_u8(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_u8(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_u8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_u8(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_i8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_i8(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_i8(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_i8(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_i8(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_i8(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_i8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_i8(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_u16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_u16(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_u16(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_u16(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_u16(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_u16(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_u16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_u16(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_i16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_i16(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_i16(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_i16(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_i16(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_i16(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_i16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_i16(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_u32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_u32(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_u32(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_u32(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_u32(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_u32(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_u32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_u32(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_i32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_i32(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_i32(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_i32(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_i32(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_i32(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_i32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_i32(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_u64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_u64(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_u64(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_u64(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_u64(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_u64(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_u64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_u64(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_i64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_i64(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_i64(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_i64(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_i64(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_i64(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_i64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_i64(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_f32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_f32(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_f32(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_f32(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_f32(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_f32(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_f32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Float = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_f32(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_f64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_f64(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_f64(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_f64(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_f64(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_f64(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_f64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_f64(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_pointer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_pointer(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_pointer(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_pointer(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_pointer(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_pointer(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_pointer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_pointer(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_rust_buffer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_rust_buffer(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_rust_buffer(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_rust_buffer(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_rust_buffer(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_rust_buffer(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_rust_buffer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_rust_buffer(
        `handle`,
        uniffiCallStatus,
    )
    fun ffi_asanee_ffi_rust_future_poll_void(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_poll_void(
        `handle`,
        `callback`,
        `callbackData`,
    )
    fun ffi_asanee_ffi_rust_future_cancel_void(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_cancel_void(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_free_void(
        `handle`: Long,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_free_void(
        `handle`,
    )
    fun ffi_asanee_ffi_rust_future_complete_void(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = asanee_ffi.cinterop.ffi_asanee_ffi_rust_future_complete_void(
        `handle`,
        uniffiCallStatus,
    )
    fun uniffi_asanee_ffi_checksum_func_loose_id(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_func_loose_id(
    )
    fun uniffi_asanee_ffi_checksum_func_qr(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_func_qr(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_accounts(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_accounts(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_activate(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_activate(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_address_qr_text(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_address_qr_text(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_btc_thb(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_btc_thb(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_cancel_login(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_cancel_login(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_check_address_name(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_check_address_name(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_check_server(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_check_server(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_connect_nwc(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_connect_nwc(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_create_pocket(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_create_pocket(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_delete_pocket(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_delete_pocket(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_disconnect(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_disconnect(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_finish_import(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_finish_import(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_history(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_history(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_import_preview(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_import_preview(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_invoice_paid(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_invoice_paid(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_login(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_login(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_look_for_income(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_look_for_income(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_make_invoice(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_make_invoice(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_move_sats(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_move_sats(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_note(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_note(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_pay(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_pay(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_prefs(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_prefs(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_quote(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_quote(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_read_payee(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_read_payee(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_recheck(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_recheck(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_refresh(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_refresh(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_renew_nwc(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_renew_nwc(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_renew_session(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_renew_session(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_set_prefs(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_set_prefs(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_snapshot(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_snapshot(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_submit_code(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_submit_code(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_update_pocket(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_update_pocket(
    )
    fun uniffi_asanee_ffi_checksum_method_asanee_use_token(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_asanee_use_token(
    )
    fun uniffi_asanee_ffi_checksum_method_secretstore_put(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_secretstore_put(
    )
    fun uniffi_asanee_ffi_checksum_method_secretstore_get(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_secretstore_get(
    )
    fun uniffi_asanee_ffi_checksum_method_secretstore_remove(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_method_secretstore_remove(
    )
    fun uniffi_asanee_ffi_checksum_constructor_asanee_open(
    ): Short = asanee_ffi.cinterop.uniffi_asanee_ffi_checksum_constructor_asanee_open(
    )
    fun ffi_asanee_ffi_uniffi_contract_version(
    ): Int = asanee_ffi.cinterop.ffi_asanee_ffi_uniffi_contract_version(
    )
    
}

public fun uniffiEnsureInitialized() {
    UniffiLib
}

// Public interface members begin here.

internal const val IDX_CALLBACK_FREE = 0
// Callback return codes
internal const val UNIFFI_CALLBACK_SUCCESS = 0
internal const val UNIFFI_CALLBACK_ERROR = 1
internal const val UNIFFI_CALLBACK_UNEXPECTED_ERROR = 2

public abstract class FfiConverterCallbackInterface<CallbackInterface: Any>: FfiConverter<CallbackInterface, Long> {
    internal val handleMap = UniffiHandleMap<CallbackInterface>()

    internal fun drop(handle: Long) {
        handleMap.remove(handle)
    }

    override fun lift(value: Long): CallbackInterface {
        return handleMap.get(value)
    }

    override fun read(buf: ByteBuffer): CallbackInterface = lift(buf.getLong())

    override fun lower(value: CallbackInterface): Long = handleMap.insert(value)

    override fun allocationSize(value: CallbackInterface): ULong = 8UL

    override fun write(value: CallbackInterface, buf: ByteBuffer) {
        buf.putLong(lower(value))
    }
}
// The cleaner interface for Object finalization code to run.
// This is the entry point to any implementation that we're using.
//
// The cleaner registers disposables and returns cleanables, so now we are
// defining a `UniffiCleaner` with a `UniffiClenaer.Cleanable` to abstract the
// different implementations available at compile time.
public interface UniffiCleaner {
    public interface Cleanable {
        public fun clean()
    }

    public fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable

    public companion object
}

private class NativeCleaner : UniffiCleaner {
    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        // Ignore value here. In Kotlin/Native, if a cleaner object is referenced by the resource
        // object, both objects might leak and cleanupAction won't be called.
        //
        // Since this cleanable instance will be referenced by the resource instance, ignoring
        // the resource and making the cleaner only reference the disposable prevents the cleaner
        // from making a reference cycle thus able to destroy the disposable at a proper moment.
        UniffiNativeCleanable(disposable)
}

private class UniffiNativeCleanable(val disposable: Disposable) : UniffiCleaner.Cleanable {
    private val cleanAction = UniffiNativeCleanAction(disposable)

    @Suppress("unused")
    @OptIn(ExperimentalNativeApi::class)
    private val cleaner = createCleaner(cleanAction, UniffiNativeCleanAction::clean)

    override fun clean() {
        cleanAction.clean()
    }

    private class UniffiNativeCleanAction(private val disposable: Disposable) {
        private val cleaned = atomic(false)
        fun clean() {
            if (cleaned.compareAndSet(false, true)) {
                disposable.destroy()
            }
        }
    }
}

private fun UniffiCleaner.Companion.create(): UniffiCleaner =
    NativeCleaner()


public object FfiConverterUInt: FfiConverter<UInt, Int> {
    override fun lift(value: Int): UInt {
        return value.toUInt()
    }

    override fun read(buf: ByteBuffer): UInt {
        return lift(buf.getInt())
    }

    override fun lower(value: UInt): Int {
        return value.toInt()
    }

    override fun allocationSize(value: UInt): ULong = 4UL

    override fun write(value: UInt, buf: ByteBuffer) {
        buf.putInt(value.toInt())
    }
}


public object FfiConverterInt: FfiConverter<Int, Int> {
    override fun lift(value: Int): Int {
        return value
    }

    override fun read(buf: ByteBuffer): Int {
        return buf.getInt()
    }

    override fun lower(value: Int): Int {
        return value
    }

    override fun allocationSize(value: Int): ULong = 4UL

    override fun write(value: Int, buf: ByteBuffer) {
        buf.putInt(value)
    }
}


public object FfiConverterLong: FfiConverter<Long, Long> {
    override fun lift(value: Long): Long {
        return value
    }

    override fun read(buf: ByteBuffer): Long {
        return buf.getLong()
    }

    override fun lower(value: Long): Long {
        return value
    }

    override fun allocationSize(value: Long): ULong = 8UL

    override fun write(value: Long, buf: ByteBuffer) {
        buf.putLong(value)
    }
}


public object FfiConverterDouble: FfiConverter<Double, Double> {
    override fun lift(value: Double): Double {
        return value
    }

    override fun read(buf: ByteBuffer): Double {
        return buf.getDouble()
    }

    override fun lower(value: Double): Double {
        return value
    }

    override fun allocationSize(value: Double): ULong = 8UL

    override fun write(value: Double, buf: ByteBuffer) {
        buf.putDouble(value)
    }
}


public object FfiConverterBoolean: FfiConverter<Boolean, Byte> {
    override fun lift(value: Byte): Boolean {
        return value.toInt() != 0
    }

    override fun read(buf: ByteBuffer): Boolean {
        return lift(buf.get())
    }

    override fun lower(value: Boolean): Byte {
        return if (value) 1.toByte() else 0.toByte()
    }

    override fun allocationSize(value: Boolean): ULong = 1UL

    override fun write(value: Boolean, buf: ByteBuffer) {
        buf.put(lower(value))
    }
}


public object FfiConverterString: FfiConverter<String, RustBufferByValue> {
    // Note: we don't inherit from FfiConverterRustBuffer, because we use a
    // special encoding when lowering/lifting.  We can use `RustBuffer.len` to
    // store our length and avoid writing it out to the buffer.
    override fun lift(value: RustBufferByValue): String {
        try {
            require(value.len <= Int.MAX_VALUE) {
        val length = value.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
            val byteArr =  value.asByteBuffer()!!.get(value.len.toInt())
            return byteArr.decodeToString()
        } finally {
            RustBufferHelper.free(value)
        }
    }

    override fun read(buf: ByteBuffer): String {
        val len = buf.getInt()
        val byteArr = buf.get(len)
        return byteArr.decodeToString()
    }

    override fun lower(value: String): RustBufferByValue {
        // TODO: prevent allocating a new byte array here
        val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
        return RustBufferHelper.allocValue(encoded.size.toULong()).apply {
            asByteBuffer()!!.put(encoded)
        }
    }

    // We aren't sure exactly how many bytes our string will be once it's UTF-8
    // encoded.  Allocate 3 bytes per UTF-16 code unit which will always be
    // enough.
    override fun allocationSize(value: String): ULong {
        val sizeForLength = 4UL
        val sizeForString = value.length.toULong() * 3UL
        return sizeForLength + sizeForString
    }

    override fun write(value: String, buf: ByteBuffer) {
        // TODO: prevent allocating a new byte array here
        val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
        buf.putInt(encoded.size)
        buf.put(encoded)
    }
}



/**
 * The whole app behind the UI. Calls marked "network" block until an answer or a deadline.
 */
public actual open class Asanee: Disposable, AsaneeInterface {

    public constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    public actual constructor(noPointer: NoPointer) {
        this.pointer = null
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(null))
    }

    protected val pointer: Pointer?
    protected val cleanable: UniffiCleaner.Cleanable

    private val wasDestroyed: kotlinx.atomicfu.AtomicBoolean = kotlinx.atomicfu.atomic(false)
    private val callCounter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    private val lock = kotlinx.atomicfu.locks.ReentrantLock()

    private fun <T> synchronized(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    actual override fun destroy() {
        // Only allow a single call to this method.
        // TODO: maybe we should log a warning if called more than once?
        if (this.wasDestroyed.compareAndSet(false, true)) {
            // This decrement always matches the initial count of 1 given at creation time.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    actual override fun close() {
        synchronized { this.destroy() }
    }

    internal inline fun <R> callWithPointer(block: (ptr: Pointer) -> R): R {
        // Check and increment the call counter, to keep the object alive.
        // This needs a compare-and-set retry loop in case of concurrent updates.
        do {
            val c = this.callCounter.value
            if (c == 0L) {
                throw IllegalStateException("${this::class::simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this::class::simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        // Now we can safely do the method call without the pointer being freed concurrently.
        try {
            return block(this.uniffiClonePointer())
        } finally {
            // This decrement always matches the increment we performed above.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    // Use a static inner class instead of a closure so as not to accidentally
    // capture `this` as part of the cleanable's action.
    private class UniffiPointerDestroyer(private val pointer: Pointer?) : Disposable {
        override fun destroy() {
            pointer?.let { ptr ->
                uniffiRustCall { status ->
                    UniffiLib.uniffi_asanee_ffi_fn_free_asanee(ptr, status)
                }
            }
        }
    }

    public fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.uniffi_asanee_ffi_fn_clone_asanee(pointer!!, status)
        }!!
    }

    
    @Throws(AsaneeException::class)
    public actual override fun `accounts`(): List<Account> {
        return FfiConverterSequenceTypeAccount.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_accounts(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(AsaneeException::class)
    public actual override fun `activate`(`accountId`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_activate(
                    it,
                    FfiConverterString.lower(`accountId`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * What the QR of a pocket's Lightning address holds; `None` when it has no address.
     */
    @Throws(AsaneeException::class)
    public actual override fun `addressQrText`(`pocketId`: kotlin.String): kotlin.String? {
        return FfiConverterOptionalString.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_address_qr_text(
                    it,
                    FfiConverterString.lower(`pocketId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network, cached for 30 seconds. Baht per bitcoin.
     */
    @Throws(AsaneeException::class)
    public actual override fun `btcThb`(): kotlin.Double {
        return FfiConverterDouble.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_btc_thb(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Drops a login that the user gave up, and its password. Waits for a `submit_code` that is under way.
     */
    public actual override fun `cancelLogin`(`ticket`: kotlin.String) {
        callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_cancel_login(
                    it,
                    FfiConverterString.lower(`ticket`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Network on LNbits.
     */
    @Throws(AsaneeException::class)
    public actual override fun `checkAddressName`(`name`: kotlin.String): AddressCheck {
        return FfiConverterTypeAddressCheck.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_check_address_name(
                    it,
                    FfiConverterString.lower(`name`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. The normalized server address when an LNbits answers there.
     */
    @Throws(AsaneeException::class)
    public actual override fun `checkServer`(`address`: kotlin.String): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_check_server(
                    it,
                    FfiConverterString.lower(`address`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. Makes and activates an NWC account.
     */
    @Throws(AsaneeException::class)
    public actual override fun `connectNwc`(`link`: kotlin.String): Account {
        return FfiConverterTypeAccount.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_connect_nwc(
                    it,
                    FfiConverterString.lower(`link`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network on LNbits.
     */
    @Throws(AsaneeException::class)
    public actual override fun `createPocket`(`draft`: PocketDraft): Pocket {
        return FfiConverterTypePocket.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_create_pocket(
                    it,
                    FfiConverterTypePocketDraft.lower(`draft`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network on LNbits. The pocket's money moves to loose first; if that fails nothing is deleted.
     */
    @Throws(AsaneeException::class)
    public actual override fun `deletePocket`(`pocketId`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_delete_pocket(
                    it,
                    FfiConverterString.lower(`pocketId`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Forgets the account and its credentials on this device. Money and wallets stay on the service, and so does the
     * LNbits token, until the next login to the same account with a password cancels it.
     */
    @Throws(AsaneeException::class)
    public actual override fun `disconnect`(`accountId`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_disconnect(
                    it,
                    FfiConverterString.lower(`accountId`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Network. Makes and activates an account with the chosen wallets as pockets.
     */
    @Throws(AsaneeException::class)
    public actual override fun `finishImport`(`ticket`: kotlin.String, `walletIds`: List<kotlin.String>): Account {
        return FfiConverterTypeAccount.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_finish_import(
                    it,
                    FfiConverterString.lower(`ticket`),
                    FfiConverterSequenceString.lower(`walletIds`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(AsaneeException::class)
    public actual override fun `history`(`filter`: HistoryFilter): History {
        return FfiConverterTypeHistory.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_history(
                    it,
                    FfiConverterTypeHistoryFilter.lower(`filter`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public actual override fun `importPreview`(`ticket`: kotlin.String): ImportPreview {
        return FfiConverterTypeImportPreview.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_import_preview(
                    it,
                    FfiConverterString.lower(`ticket`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. Credits the pocket once when it is.
     */
    @Throws(AsaneeException::class)
    public actual override fun `invoicePaid`(`paymentHash`: kotlin.String): kotlin.Boolean {
        return FfiConverterBoolean.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_invoice_paid(
                    it,
                    FfiConverterString.lower(`paymentHash`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. The password is used once and never stored.
     */
    @Throws(AsaneeException::class)
    public actual override fun `login`(`server`: kotlin.String, `username`: kotlin.String, `password`: kotlin.String): LoginStep {
        return FfiConverterTypeLoginStep.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_login(
                    it,
                    FfiConverterString.lower(`server`),
                    FfiConverterString.lower(`username`),
                    FfiConverterString.lower(`password`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. Refreshes every account and returns the money that came in since something last looked.
     */
    @Throws(AsaneeException::class)
    public actual override fun `lookForIncome`(): List<Income> {
        return FfiConverterSequenceTypeIncome.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_look_for_income(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public actual override fun `makeInvoice`(`pocketId`: kotlin.String, `amount`: kotlin.Long): Invoice {
        return FfiConverterTypeInvoice.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_make_invoice(
                    it,
                    FfiConverterString.lower(`pocketId`),
                    FfiConverterLong.lower(`amount`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network on LNbits. Either end may be `loose_id()`.
     */
    @Throws(AsaneeException::class)
    public actual override fun `moveSats`(`from`: kotlin.String, `to`: kotlin.String, `amount`: kotlin.Long) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_move_sats(
                    it,
                    FfiConverterString.lower(`from`),
                    FfiConverterString.lower(`to`),
                    FfiConverterLong.lower(`amount`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Adds a line to the journal of the background search for income. Must not hold a credential or an amount.
     */
    public actual override fun `note`(`what`: kotlin.String) {
        callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_note(
                    it,
                    FfiConverterString.lower(`what`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Network. An error means nothing was sent.
     */
    @Throws(AsaneeException::class)
    public actual override fun `pay`(`ticket`: kotlin.String, `amount`: kotlin.Long, `pocketId`: kotlin.String): Payment {
        return FfiConverterTypePayment.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_pay(
                    it,
                    FfiConverterString.lower(`ticket`),
                    FfiConverterLong.lower(`amount`),
                    FfiConverterString.lower(`pocketId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(AsaneeException::class)
    public actual override fun `prefs`(): Prefs {
        return FfiConverterTypePrefs.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_prefs(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Without the network.
     */
    @Throws(AsaneeException::class)
    public actual override fun `quote`(`ticket`: kotlin.String, `amount`: kotlin.Long, `pocketId`: kotlin.String): Quote {
        return FfiConverterTypeQuote.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_quote(
                    it,
                    FfiConverterString.lower(`ticket`),
                    FfiConverterLong.lower(`amount`),
                    FfiConverterString.lower(`pocketId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network for a Lightning address or an LNURL.
     */
    @Throws(AsaneeException::class)
    public actual override fun `readPayee`(`text`: kotlin.String): Payee {
        return FfiConverterTypePayee.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_read_payee(
                    it,
                    FfiConverterString.lower(`text`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. Looks up a payment that was `Checking`; never sends anything.
     */
    @Throws(AsaneeException::class)
    public actual override fun `recheck`(`txId`: kotlin.String): PayOutcome {
        return FfiConverterTypePayOutcome.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_recheck(
                    it,
                    FfiConverterString.lower(`txId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. Balances, new transactions and unresolved payments of the active account. Returns the money that came
     * in since something last looked.
     */
    @Throws(AsaneeException::class)
    public actual override fun `refresh`(): List<Income> {
        return FfiConverterSequenceTypeIncome.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_refresh(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network.
     */
    @Throws(AsaneeException::class)
    public actual override fun `renewNwc`(`accountId`: kotlin.String, `link`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_renew_nwc(
                    it,
                    FfiConverterString.lower(`accountId`),
                    FfiConverterString.lower(`link`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Network. Gives an account whose session expired the credentials of a ready ticket.
     */
    @Throws(AsaneeException::class)
    public actual override fun `renewSession`(`accountId`: kotlin.String, `ticket`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_renew_session(
                    it,
                    FfiConverterString.lower(`accountId`),
                    FfiConverterString.lower(`ticket`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(AsaneeException::class)
    public actual override fun `setPrefs`(`prefs`: Prefs) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_set_prefs(
                    it,
                    FfiConverterTypePrefs.lower(`prefs`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * The active account as last seen, without the network. `None` when no account is connected.
     */
    @Throws(AsaneeException::class)
    public actual override fun `snapshot`(): Snapshot? {
        return FfiConverterOptionalTypeSnapshot.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_snapshot(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. On `WrongCode` the ticket stays usable; on `CodeExpired` it does not.
     */
    @Throws(AsaneeException::class)
    public actual override fun `submitCode`(`ticket`: kotlin.String, `code`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_submit_code(
                    it,
                    FfiConverterString.lower(`ticket`),
                    FfiConverterString.lower(`code`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Network when the name or address changes.
     */
    @Throws(AsaneeException::class)
    public actual override fun `updatePocket`(`pocketId`: kotlin.String, `draft`: PocketDraft): Pocket {
        return FfiConverterTypePocket.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_update_pocket(
                    it,
                    FfiConverterString.lower(`pocketId`),
                    FfiConverterTypePocketDraft.lower(`draft`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Network. Returns a ready ticket.
     */
    @Throws(AsaneeException::class)
    public actual override fun `useToken`(`server`: kotlin.String, `token`: kotlin.String): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_asanee_use_token(
                    it,
                    FfiConverterString.lower(`server`),
                    FfiConverterString.lower(`token`),
                    uniffiRustCallStatus,
                )
            }
        })
    }


    
    public actual companion object {
        
        @Throws(AsaneeException::class)
        public actual fun `open`(`dbPath`: kotlin.String, `secrets`: SecretStore): Asanee {
            return FfiConverterTypeAsanee.lift(uniffiRustCallWithError(AsaneeExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_constructor_asanee_open(
                    FfiConverterString.lower(`dbPath`),
                    FfiConverterTypeSecretStore.lower(`secrets`),
                    uniffiRustCallStatus,
                )
            }!!)
        }

        
    }
    
}





public object FfiConverterTypeAsanee: FfiConverter<Asanee, Pointer> {

    override fun lower(value: Asanee): Pointer {
        return value.uniffiClonePointer()
    }

    override fun lift(value: Pointer): Asanee {
        return Asanee(value)
    }

    override fun read(buf: ByteBuffer): Asanee {
        // The Rust code always writes pointers as 8 bytes, and will
        // fail to compile if they don't fit.
        return lift(buf.getLong().toPointer())
    }

    override fun allocationSize(value: Asanee): ULong = 8UL

    override fun write(value: Asanee, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
}



/**
 * Implemented on the platform side with the Keychain or the Keystore. Holds every credential;
 * none is ever written to the database.
 */
public actual open class SecretStoreImpl: Disposable, SecretStore {

    public constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    public actual constructor(noPointer: NoPointer) {
        this.pointer = null
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(null))
    }

    protected val pointer: Pointer?
    protected val cleanable: UniffiCleaner.Cleanable

    private val wasDestroyed: kotlinx.atomicfu.AtomicBoolean = kotlinx.atomicfu.atomic(false)
    private val callCounter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    private val lock = kotlinx.atomicfu.locks.ReentrantLock()

    private fun <T> synchronized(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    actual override fun destroy() {
        // Only allow a single call to this method.
        // TODO: maybe we should log a warning if called more than once?
        if (this.wasDestroyed.compareAndSet(false, true)) {
            // This decrement always matches the initial count of 1 given at creation time.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    actual override fun close() {
        synchronized { this.destroy() }
    }

    internal inline fun <R> callWithPointer(block: (ptr: Pointer) -> R): R {
        // Check and increment the call counter, to keep the object alive.
        // This needs a compare-and-set retry loop in case of concurrent updates.
        do {
            val c = this.callCounter.value
            if (c == 0L) {
                throw IllegalStateException("${this::class::simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this::class::simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        // Now we can safely do the method call without the pointer being freed concurrently.
        try {
            return block(this.uniffiClonePointer())
        } finally {
            // This decrement always matches the increment we performed above.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    // Use a static inner class instead of a closure so as not to accidentally
    // capture `this` as part of the cleanable's action.
    private class UniffiPointerDestroyer(private val pointer: Pointer?) : Disposable {
        override fun destroy() {
            pointer?.let { ptr ->
                uniffiRustCall { status ->
                    UniffiLib.uniffi_asanee_ffi_fn_free_secretstore(ptr, status)
                }
            }
        }
    }

    public fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.uniffi_asanee_ffi_fn_clone_secretstore(pointer!!, status)
        }!!
    }

    
    public actual override fun `put`(`key`: kotlin.String, `value`: kotlin.String) {
        callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_secretstore_put(
                    it,
                    FfiConverterString.lower(`key`),
                    FfiConverterString.lower(`value`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    public actual override fun `get`(`key`: kotlin.String): kotlin.String? {
        return FfiConverterOptionalString.lift(callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_secretstore_get(
                    it,
                    FfiConverterString.lower(`key`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    public actual override fun `remove`(`key`: kotlin.String) {
        callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_asanee_ffi_fn_method_secretstore_remove(
                    it,
                    FfiConverterString.lower(`key`),
                    uniffiRustCallStatus,
                )
            }
        }
    }


    
    
    public actual companion object
    
}





public object FfiConverterTypeSecretStore: FfiConverter<SecretStore, Pointer> {
    internal val handleMap = UniffiHandleMap<SecretStore>()

    override fun lower(value: SecretStore): Pointer {
        return handleMap.insert(value).toPointer()
    }

    override fun lift(value: Pointer): SecretStore {
        return SecretStoreImpl(value)
    }

    override fun read(buf: ByteBuffer): SecretStore {
        // The Rust code always writes pointers as 8 bytes, and will
        // fail to compile if they don't fit.
        return lift(buf.getLong().toPointer())
    }

    override fun allocationSize(value: SecretStore): ULong = 8UL

    override fun write(value: SecretStore, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
}


// Put the implementation in an object so we don't pollute the top-level namespace
internal object uniffiCallbackInterfaceSecretStore {
    internal fun `put`(
        `uniffiHandle`: Long,
        `key`: RustBufferByValue,
        `value`: RustBufferByValue,
        `uniffiOutReturn`: Pointer,
        uniffiCallStatus: UniffiRustCallStatus,
    ) {
        val uniffiObj = FfiConverterTypeSecretStore.handleMap.get(uniffiHandle)
        val makeCall = { ->
            uniffiObj.`put`(
                FfiConverterString.lift(`key`),
                FfiConverterString.lift(`value`),
            )
        }
        val writeReturn = { _: Unit ->
            @Suppress("UNUSED_EXPRESSION")
            uniffiOutReturn
            Unit
        }
        uniffiTraitInterfaceCall(uniffiCallStatus, makeCall, writeReturn)
    }
    
    internal fun `get`(
        `uniffiHandle`: Long,
        `key`: RustBufferByValue,
        `uniffiOutReturn`: RustBuffer,
        uniffiCallStatus: UniffiRustCallStatus,
    ) {
        val uniffiObj = FfiConverterTypeSecretStore.handleMap.get(uniffiHandle)
        val makeCall = { ->
            uniffiObj.`get`(
                FfiConverterString.lift(`key`),
            )
        }
        val writeReturn = { uniffiResultValue: kotlin.String? ->
            uniffiOutReturn.setValue(FfiConverterOptionalString.lower(uniffiResultValue))
        }
        uniffiTraitInterfaceCall(uniffiCallStatus, makeCall, writeReturn)
    }
    
    internal fun `remove`(
        `uniffiHandle`: Long,
        `key`: RustBufferByValue,
        `uniffiOutReturn`: Pointer,
        uniffiCallStatus: UniffiRustCallStatus,
    ) {
        val uniffiObj = FfiConverterTypeSecretStore.handleMap.get(uniffiHandle)
        val makeCall = { ->
            uniffiObj.`remove`(
                FfiConverterString.lift(`key`),
            )
        }
        val writeReturn = { _: Unit ->
            @Suppress("UNUSED_EXPRESSION")
            uniffiOutReturn
            Unit
        }
        uniffiTraitInterfaceCall(uniffiCallStatus, makeCall, writeReturn)
    }
    
    internal fun uniffiFree(handle: Long) {
        FfiConverterTypeSecretStore.handleMap.remove(handle)
    }

    internal val vtable = nativeHeap.alloc<asanee_ffi.cinterop.UniffiVTableCallbackInterfaceSecretStore> {
        @Suppress("UNCHECKED_CAST")
        this.`put` = staticCFunction {
            `uniffiHandle`: Long,
            `key`: RustBufferByValue,
            `value`: RustBufferByValue,
            `uniffiOutReturn`: Pointer,
            uniffiCallStatus: UniffiRustCallStatus,
            ->
            uniffiCallbackInterfaceSecretStore.`put`(
                `uniffiHandle`,
                `key`,
                `value`,
                `uniffiOutReturn`,
                uniffiCallStatus,
            )
        } as asanee_ffi.cinterop.UniffiCallbackInterfaceSecretStoreMethod0
        @Suppress("UNCHECKED_CAST")
        this.`get` = staticCFunction {
            `uniffiHandle`: Long,
            `key`: RustBufferByValue,
            `uniffiOutReturn`: RustBuffer,
            uniffiCallStatus: UniffiRustCallStatus,
            ->
            uniffiCallbackInterfaceSecretStore.`get`(
                `uniffiHandle`,
                `key`,
                `uniffiOutReturn`,
                uniffiCallStatus,
            )
        } as asanee_ffi.cinterop.UniffiCallbackInterfaceSecretStoreMethod1
        @Suppress("UNCHECKED_CAST")
        this.`remove` = staticCFunction {
            `uniffiHandle`: Long,
            `key`: RustBufferByValue,
            `uniffiOutReturn`: Pointer,
            uniffiCallStatus: UniffiRustCallStatus,
            ->
            uniffiCallbackInterfaceSecretStore.`remove`(
                `uniffiHandle`,
                `key`,
                `uniffiOutReturn`,
                uniffiCallStatus,
            )
        } as asanee_ffi.cinterop.UniffiCallbackInterfaceSecretStoreMethod2
        this.uniffiFree = staticCFunction { handle: Long ->
            uniffiCallbackInterfaceSecretStore.uniffiFree(handle)
        }
    }.ptr

    internal fun register(lib: UniffiLib) {
        lib.uniffi_asanee_ffi_fn_init_callback_vtable_secretstore(vtable)
    }
}




public object FfiConverterTypeAccount: FfiConverterRustBuffer<Account> {
    override fun read(buf: ByteBuffer): Account {
        return Account(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeBackend.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Account): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterTypeBackend.allocationSize(value.`backend`) +
            FfiConverterString.allocationSize(value.`host`) +
            FfiConverterLong.allocationSize(value.`total`) +
            FfiConverterBoolean.allocationSize(value.`active`)
    )

    override fun write(value: Account, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterTypeBackend.write(value.`backend`, buf)
        FfiConverterString.write(value.`host`, buf)
        FfiConverterLong.write(value.`total`, buf)
        FfiConverterBoolean.write(value.`active`, buf)
    }
}




public object FfiConverterTypeHistory: FfiConverterRustBuffer<History> {
    override fun read(buf: ByteBuffer): History {
        return History(
            FfiConverterSequenceTypeTx.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: History): ULong = (
            FfiConverterSequenceTypeTx.allocationSize(value.`txs`) +
            FfiConverterLong.allocationSize(value.`moneyIn`) +
            FfiConverterLong.allocationSize(value.`moneyOut`) +
            FfiConverterBoolean.allocationSize(value.`hasOlder`) +
            FfiConverterBoolean.allocationSize(value.`hasNewer`)
    )

    override fun write(value: History, buf: ByteBuffer) {
        FfiConverterSequenceTypeTx.write(value.`txs`, buf)
        FfiConverterLong.write(value.`moneyIn`, buf)
        FfiConverterLong.write(value.`moneyOut`, buf)
        FfiConverterBoolean.write(value.`hasOlder`, buf)
        FfiConverterBoolean.write(value.`hasNewer`, buf)
    }
}




public object FfiConverterTypeHistoryFilter: FfiConverterRustBuffer<HistoryFilter> {
    override fun read(buf: ByteBuffer): HistoryFilter {
        return HistoryFilter(
            FfiConverterInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalTypeTxKind.read(buf),
        )
    }

    override fun allocationSize(value: HistoryFilter): ULong = (
            FfiConverterInt.allocationSize(value.`year`) +
            FfiConverterUInt.allocationSize(value.`month`) +
            FfiConverterOptionalString.allocationSize(value.`pocket`) +
            FfiConverterOptionalTypeTxKind.allocationSize(value.`kind`)
    )

    override fun write(value: HistoryFilter, buf: ByteBuffer) {
        FfiConverterInt.write(value.`year`, buf)
        FfiConverterUInt.write(value.`month`, buf)
        FfiConverterOptionalString.write(value.`pocket`, buf)
        FfiConverterOptionalTypeTxKind.write(value.`kind`, buf)
    }
}




public object FfiConverterTypeImportPreview: FfiConverterRustBuffer<ImportPreview> {
    override fun read(buf: ByteBuffer): ImportPreview {
        return ImportPreview(
            FfiConverterTypeImportWallet.read(buf),
            FfiConverterSequenceTypeImportWallet.read(buf),
        )
    }

    override fun allocationSize(value: ImportPreview): ULong = (
            FfiConverterTypeImportWallet.allocationSize(value.`main`) +
            FfiConverterSequenceTypeImportWallet.allocationSize(value.`others`)
    )

    override fun write(value: ImportPreview, buf: ByteBuffer) {
        FfiConverterTypeImportWallet.write(value.`main`, buf)
        FfiConverterSequenceTypeImportWallet.write(value.`others`, buf)
    }
}




public object FfiConverterTypeImportWallet: FfiConverterRustBuffer<ImportWallet> {
    override fun read(buf: ByteBuffer): ImportWallet {
        return ImportWallet(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: ImportWallet): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterLong.allocationSize(value.`balance`)
    )

    override fun write(value: ImportWallet, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterLong.write(value.`balance`, buf)
    }
}




public object FfiConverterTypeIncome: FfiConverterRustBuffer<Income> {
    override fun read(buf: ByteBuffer): Income {
        return Income(
            FfiConverterOptionalString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: Income): ULong = (
            FfiConverterOptionalString.allocationSize(value.`pocket`) +
            FfiConverterLong.allocationSize(value.`amount`)
    )

    override fun write(value: Income, buf: ByteBuffer) {
        FfiConverterOptionalString.write(value.`pocket`, buf)
        FfiConverterLong.write(value.`amount`, buf)
    }
}




public object FfiConverterTypeInvoice: FfiConverterRustBuffer<Invoice> {
    override fun read(buf: ByteBuffer): Invoice {
        return Invoice(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: Invoice): ULong = (
            FfiConverterString.allocationSize(value.`bolt11`) +
            FfiConverterString.allocationSize(value.`paymentHash`) +
            FfiConverterLong.allocationSize(value.`amount`) +
            FfiConverterLong.allocationSize(value.`expiresAt`)
    )

    override fun write(value: Invoice, buf: ByteBuffer) {
        FfiConverterString.write(value.`bolt11`, buf)
        FfiConverterString.write(value.`paymentHash`, buf)
        FfiConverterLong.write(value.`amount`, buf)
        FfiConverterLong.write(value.`expiresAt`, buf)
    }
}




public object FfiConverterTypePayee: FfiConverterRustBuffer<Payee> {
    override fun read(buf: ByteBuffer): Payee {
        return Payee(
            FfiConverterString.read(buf),
            FfiConverterTypePayeeKind.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: Payee): ULong = (
            FfiConverterString.allocationSize(value.`ticket`) +
            FfiConverterTypePayeeKind.allocationSize(value.`kind`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterOptionalString.allocationSize(value.`note`) +
            FfiConverterOptionalLong.allocationSize(value.`fixedAmount`) +
            FfiConverterLong.allocationSize(value.`min`) +
            FfiConverterLong.allocationSize(value.`max`)
    )

    override fun write(value: Payee, buf: ByteBuffer) {
        FfiConverterString.write(value.`ticket`, buf)
        FfiConverterTypePayeeKind.write(value.`kind`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterOptionalString.write(value.`note`, buf)
        FfiConverterOptionalLong.write(value.`fixedAmount`, buf)
        FfiConverterLong.write(value.`min`, buf)
        FfiConverterLong.write(value.`max`, buf)
    }
}




public object FfiConverterTypePayment: FfiConverterRustBuffer<Payment> {
    override fun read(buf: ByteBuffer): Payment {
        return Payment(
            FfiConverterString.read(buf),
            FfiConverterTypePayOutcome.read(buf),
        )
    }

    override fun allocationSize(value: Payment): ULong = (
            FfiConverterString.allocationSize(value.`txId`) +
            FfiConverterTypePayOutcome.allocationSize(value.`outcome`)
    )

    override fun write(value: Payment, buf: ByteBuffer) {
        FfiConverterString.write(value.`txId`, buf)
        FfiConverterTypePayOutcome.write(value.`outcome`, buf)
    }
}




public object FfiConverterTypePocket: FfiConverterRustBuffer<Pocket> {
    override fun read(buf: ByteBuffer): Pocket {
        return Pocket(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: Pocket): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterLong.allocationSize(value.`balance`) +
            FfiConverterLong.allocationSize(value.`goal`) +
            FfiConverterString.allocationSize(value.`icon`) +
            FfiConverterUInt.allocationSize(value.`color`) +
            FfiConverterOptionalString.allocationSize(value.`address`)
    )

    override fun write(value: Pocket, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterLong.write(value.`balance`, buf)
        FfiConverterLong.write(value.`goal`, buf)
        FfiConverterString.write(value.`icon`, buf)
        FfiConverterUInt.write(value.`color`, buf)
        FfiConverterOptionalString.write(value.`address`, buf)
    }
}




public object FfiConverterTypePocketDraft: FfiConverterRustBuffer<PocketDraft> {
    override fun read(buf: ByteBuffer): PocketDraft {
        return PocketDraft(
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: PocketDraft): ULong = (
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterLong.allocationSize(value.`goal`) +
            FfiConverterString.allocationSize(value.`icon`) +
            FfiConverterUInt.allocationSize(value.`color`) +
            FfiConverterOptionalString.allocationSize(value.`addressName`)
    )

    override fun write(value: PocketDraft, buf: ByteBuffer) {
        FfiConverterString.write(value.`name`, buf)
        FfiConverterLong.write(value.`goal`, buf)
        FfiConverterString.write(value.`icon`, buf)
        FfiConverterUInt.write(value.`color`, buf)
        FfiConverterOptionalString.write(value.`addressName`, buf)
    }
}




public object FfiConverterTypePrefs: FfiConverterRustBuffer<Prefs> {
    override fun read(buf: ByteBuffer): Prefs {
        return Prefs(
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterTypeTheme.read(buf),
            FfiConverterTypeLanguage.read(buf),
        )
    }

    override fun allocationSize(value: Prefs): ULong = (
            FfiConverterBoolean.allocationSize(value.`lockOnOpen`) +
            FfiConverterBoolean.allocationSize(value.`askBeforePay`) +
            FfiConverterBoolean.allocationSize(value.`hideOnOpen`) +
            FfiConverterBoolean.allocationSize(value.`bahtFirst`) +
            FfiConverterBoolean.allocationSize(value.`notify`) +
            FfiConverterTypeTheme.allocationSize(value.`theme`) +
            FfiConverterTypeLanguage.allocationSize(value.`language`)
    )

    override fun write(value: Prefs, buf: ByteBuffer) {
        FfiConverterBoolean.write(value.`lockOnOpen`, buf)
        FfiConverterBoolean.write(value.`askBeforePay`, buf)
        FfiConverterBoolean.write(value.`hideOnOpen`, buf)
        FfiConverterBoolean.write(value.`bahtFirst`, buf)
        FfiConverterBoolean.write(value.`notify`, buf)
        FfiConverterTypeTheme.write(value.`theme`, buf)
        FfiConverterTypeLanguage.write(value.`language`, buf)
    }
}




public object FfiConverterTypeQr: FfiConverterRustBuffer<Qr> {
    override fun read(buf: ByteBuffer): Qr {
        return Qr(
            FfiConverterUInt.read(buf),
            FfiConverterSequenceBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Qr): ULong = (
            FfiConverterUInt.allocationSize(value.`size`) +
            FfiConverterSequenceBoolean.allocationSize(value.`dark`)
    )

    override fun write(value: Qr, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`size`, buf)
        FfiConverterSequenceBoolean.write(value.`dark`, buf)
    }
}




public object FfiConverterTypeQuote: FfiConverterRustBuffer<Quote> {
    override fun read(buf: ByteBuffer): Quote {
        return Quote(
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Quote): ULong = (
            FfiConverterLong.allocationSize(value.`amount`) +
            FfiConverterLong.allocationSize(value.`maxFee`) +
            FfiConverterLong.allocationSize(value.`shortBy`) +
            FfiConverterLong.allocationSize(value.`leftAfter`) +
            FfiConverterBoolean.allocationSize(value.`twinChecking`)
    )

    override fun write(value: Quote, buf: ByteBuffer) {
        FfiConverterLong.write(value.`amount`, buf)
        FfiConverterLong.write(value.`maxFee`, buf)
        FfiConverterLong.write(value.`shortBy`, buf)
        FfiConverterLong.write(value.`leftAfter`, buf)
        FfiConverterBoolean.write(value.`twinChecking`, buf)
    }
}




public object FfiConverterTypeSnapshot: FfiConverterRustBuffer<Snapshot> {
    override fun read(buf: ByteBuffer): Snapshot {
        return Snapshot(
            FfiConverterTypeAccount.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterSequenceTypePocket.read(buf),
            FfiConverterSequenceTypeTx.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Snapshot): ULong = (
            FfiConverterTypeAccount.allocationSize(value.`account`) +
            FfiConverterOptionalString.allocationSize(value.`addressDomain`) +
            FfiConverterLong.allocationSize(value.`total`) +
            FfiConverterLong.allocationSize(value.`loose`) +
            FfiConverterSequenceTypePocket.allocationSize(value.`pockets`) +
            FfiConverterSequenceTypeTx.allocationSize(value.`checking`) +
            FfiConverterOptionalLong.allocationSize(value.`refreshedAt`) +
            FfiConverterBoolean.allocationSize(value.`sessionExpired`)
    )

    override fun write(value: Snapshot, buf: ByteBuffer) {
        FfiConverterTypeAccount.write(value.`account`, buf)
        FfiConverterOptionalString.write(value.`addressDomain`, buf)
        FfiConverterLong.write(value.`total`, buf)
        FfiConverterLong.write(value.`loose`, buf)
        FfiConverterSequenceTypePocket.write(value.`pockets`, buf)
        FfiConverterSequenceTypeTx.write(value.`checking`, buf)
        FfiConverterOptionalLong.write(value.`refreshedAt`, buf)
        FfiConverterBoolean.write(value.`sessionExpired`, buf)
    }
}




public object FfiConverterTypeTx: FfiConverterRustBuffer<Tx> {
    override fun read(buf: ByteBuffer): Tx {
        return Tx(
            FfiConverterString.read(buf),
            FfiConverterTypeTxKind.read(buf),
            FfiConverterTypeTxState.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: Tx): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterTypeTxKind.allocationSize(value.`kind`) +
            FfiConverterTypeTxState.allocationSize(value.`state`) +
            FfiConverterString.allocationSize(value.`pocket`) +
            FfiConverterOptionalString.allocationSize(value.`toPocket`) +
            FfiConverterString.allocationSize(value.`title`) +
            FfiConverterLong.allocationSize(value.`amount`) +
            FfiConverterLong.allocationSize(value.`fee`) +
            FfiConverterLong.allocationSize(value.`at`)
    )

    override fun write(value: Tx, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterTypeTxKind.write(value.`kind`, buf)
        FfiConverterTypeTxState.write(value.`state`, buf)
        FfiConverterString.write(value.`pocket`, buf)
        FfiConverterOptionalString.write(value.`toPocket`, buf)
        FfiConverterString.write(value.`title`, buf)
        FfiConverterLong.write(value.`amount`, buf)
        FfiConverterLong.write(value.`fee`, buf)
        FfiConverterLong.write(value.`at`, buf)
    }
}





public object FfiConverterTypeAddressCheck: FfiConverterRustBuffer<AddressCheck> {
    override fun read(buf: ByteBuffer): AddressCheck = try {
        AddressCheck.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: AddressCheck): ULong = 4UL

    override fun write(value: AddressCheck, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




public object AsaneeExceptionErrorHandler : UniffiRustCallStatusErrorHandler<AsaneeException> {
    override fun lift(errorBuf: RustBufferByValue): AsaneeException = FfiConverterTypeAsaneeError.lift(errorBuf)
}

public object FfiConverterTypeAsaneeError : FfiConverterRustBuffer<AsaneeException> {
    override fun read(buf: ByteBuffer): AsaneeException {
        return when (buf.getInt()) {
            1 -> AsaneeException.Unreachable(
                FfiConverterString.read(buf),
                )
            2 -> AsaneeException.WrongPassword()
            3 -> AsaneeException.WrongCode()
            4 -> AsaneeException.CodeExpired()
            5 -> AsaneeException.TwoFactorNotSetUp()
            6 -> AsaneeException.TokenRefused()
            7 -> AsaneeException.BadConnectionLink()
            8 -> AsaneeException.SessionExpired()
            9 -> AsaneeException.AddressTaken()
            10 -> AsaneeException.Insufficient(
                FfiConverterLong.read(buf),
                )
            11 -> AsaneeException.OutOfRange(
                FfiConverterLong.read(buf),
                FfiConverterLong.read(buf),
                )
            12 -> AsaneeException.NotPayable()
            13 -> AsaneeException.InvoiceExpired()
            14 -> AsaneeException.AlreadyPaid()
            15 -> AsaneeException.Unsupported(
                FfiConverterString.read(buf),
                )
            16 -> AsaneeException.Service(
                FfiConverterString.read(buf),
                )
            17 -> AsaneeException.Payee(
                FfiConverterString.read(buf),
                )
            18 -> AsaneeException.ConnectedElsewhere(
                FfiConverterString.read(buf),
                )
            19 -> AsaneeException.AwaitingPayment(
                FfiConverterLong.read(buf),
                )
            20 -> AsaneeException.Database(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid error enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: AsaneeException): ULong {
        return when (value) {
            is AsaneeException.Unreachable -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`host`)
            )
            is AsaneeException.WrongPassword -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.WrongCode -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.CodeExpired -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.TwoFactorNotSetUp -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.TokenRefused -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.BadConnectionLink -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.SessionExpired -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.AddressTaken -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.Insufficient -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterLong.allocationSize(value.`shortBy`)
            )
            is AsaneeException.OutOfRange -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterLong.allocationSize(value.`min`)
                + FfiConverterLong.allocationSize(value.`max`)
            )
            is AsaneeException.NotPayable -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.InvoiceExpired -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.AlreadyPaid -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is AsaneeException.Unsupported -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is AsaneeException.Service -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is AsaneeException.Payee -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is AsaneeException.ConnectedElsewhere -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`host`)
            )
            is AsaneeException.AwaitingPayment -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterLong.allocationSize(value.`until`)
            )
            is AsaneeException.Database -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
        }
    }

    override fun write(value: AsaneeException, buf: ByteBuffer) {
        when (value) {
            is AsaneeException.Unreachable -> {
                buf.putInt(1)
                FfiConverterString.write(value.`host`, buf)
                Unit
            }
            is AsaneeException.WrongPassword -> {
                buf.putInt(2)
                Unit
            }
            is AsaneeException.WrongCode -> {
                buf.putInt(3)
                Unit
            }
            is AsaneeException.CodeExpired -> {
                buf.putInt(4)
                Unit
            }
            is AsaneeException.TwoFactorNotSetUp -> {
                buf.putInt(5)
                Unit
            }
            is AsaneeException.TokenRefused -> {
                buf.putInt(6)
                Unit
            }
            is AsaneeException.BadConnectionLink -> {
                buf.putInt(7)
                Unit
            }
            is AsaneeException.SessionExpired -> {
                buf.putInt(8)
                Unit
            }
            is AsaneeException.AddressTaken -> {
                buf.putInt(9)
                Unit
            }
            is AsaneeException.Insufficient -> {
                buf.putInt(10)
                FfiConverterLong.write(value.`shortBy`, buf)
                Unit
            }
            is AsaneeException.OutOfRange -> {
                buf.putInt(11)
                FfiConverterLong.write(value.`min`, buf)
                FfiConverterLong.write(value.`max`, buf)
                Unit
            }
            is AsaneeException.NotPayable -> {
                buf.putInt(12)
                Unit
            }
            is AsaneeException.InvoiceExpired -> {
                buf.putInt(13)
                Unit
            }
            is AsaneeException.AlreadyPaid -> {
                buf.putInt(14)
                Unit
            }
            is AsaneeException.Unsupported -> {
                buf.putInt(15)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is AsaneeException.Service -> {
                buf.putInt(16)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is AsaneeException.Payee -> {
                buf.putInt(17)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is AsaneeException.ConnectedElsewhere -> {
                buf.putInt(18)
                FfiConverterString.write(value.`host`, buf)
                Unit
            }
            is AsaneeException.AwaitingPayment -> {
                buf.putInt(19)
                FfiConverterLong.write(value.`until`, buf)
                Unit
            }
            is AsaneeException.Database -> {
                buf.putInt(20)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypeBackend: FfiConverterRustBuffer<Backend> {
    override fun read(buf: ByteBuffer): Backend = try {
        Backend.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Backend): ULong = 4UL

    override fun write(value: Backend, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeLanguage: FfiConverterRustBuffer<Language> {
    override fun read(buf: ByteBuffer): Language = try {
        Language.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Language): ULong = 4UL

    override fun write(value: Language, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeLoginStep : FfiConverterRustBuffer<LoginStep>{
    override fun read(buf: ByteBuffer): LoginStep {
        return when(buf.getInt()) {
            1 -> LoginStep.NeedsCode(
                FfiConverterString.read(buf),
                )
            2 -> LoginStep.Ready(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: LoginStep): ULong = when(value) {
        is LoginStep.NeedsCode -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterString.allocationSize(value.`ticket`)
            )
        }
        is LoginStep.Ready -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterString.allocationSize(value.`ticket`)
            )
        }
    }

    override fun write(value: LoginStep, buf: ByteBuffer) {
        when(value) {
            is LoginStep.NeedsCode -> {
                buf.putInt(1)
                FfiConverterString.write(value.`ticket`, buf)
                Unit
            }
            is LoginStep.Ready -> {
                buf.putInt(2)
                FfiConverterString.write(value.`ticket`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypePayOutcome : FfiConverterRustBuffer<PayOutcome>{
    override fun read(buf: ByteBuffer): PayOutcome {
        return when(buf.getInt()) {
            1 -> PayOutcome.Paid(
                FfiConverterLong.read(buf),
                )
            2 -> PayOutcome.Failed(
                FfiConverterString.read(buf),
                )
            3 -> PayOutcome.Checking
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: PayOutcome): ULong = when(value) {
        is PayOutcome.Paid -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterLong.allocationSize(value.`fee`)
            )
        }
        is PayOutcome.Failed -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
        }
        is PayOutcome.Checking -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
    }

    override fun write(value: PayOutcome, buf: ByteBuffer) {
        when(value) {
            is PayOutcome.Paid -> {
                buf.putInt(1)
                FfiConverterLong.write(value.`fee`, buf)
                Unit
            }
            is PayOutcome.Failed -> {
                buf.putInt(2)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PayOutcome.Checking -> {
                buf.putInt(3)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypePayeeKind: FfiConverterRustBuffer<PayeeKind> {
    override fun read(buf: ByteBuffer): PayeeKind = try {
        PayeeKind.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: PayeeKind): ULong = 4UL

    override fun write(value: PayeeKind, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeTheme: FfiConverterRustBuffer<Theme> {
    override fun read(buf: ByteBuffer): Theme = try {
        Theme.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Theme): ULong = 4UL

    override fun write(value: Theme, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeTxKind: FfiConverterRustBuffer<TxKind> {
    override fun read(buf: ByteBuffer): TxKind = try {
        TxKind.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: TxKind): ULong = 4UL

    override fun write(value: TxKind, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeTxState: FfiConverterRustBuffer<TxState> {
    override fun read(buf: ByteBuffer): TxState = try {
        TxState.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: TxState): ULong = 4UL

    override fun write(value: TxState, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




public object FfiConverterOptionalLong: FfiConverterRustBuffer<kotlin.Long?> {
    override fun read(buf: ByteBuffer): kotlin.Long? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterLong.read(buf)
    }

    override fun allocationSize(value: kotlin.Long?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterLong.allocationSize(value)
        }
    }

    override fun write(value: kotlin.Long?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterLong.write(value, buf)
        }
    }
}




public object FfiConverterOptionalString: FfiConverterRustBuffer<kotlin.String?> {
    override fun read(buf: ByteBuffer): kotlin.String? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterString.read(buf)
    }

    override fun allocationSize(value: kotlin.String?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterString.allocationSize(value)
        }
    }

    override fun write(value: kotlin.String?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterString.write(value, buf)
        }
    }
}




public object FfiConverterOptionalTypeQr: FfiConverterRustBuffer<Qr?> {
    override fun read(buf: ByteBuffer): Qr? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeQr.read(buf)
    }

    override fun allocationSize(value: Qr?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeQr.allocationSize(value)
        }
    }

    override fun write(value: Qr?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeQr.write(value, buf)
        }
    }
}




public object FfiConverterOptionalTypeSnapshot: FfiConverterRustBuffer<Snapshot?> {
    override fun read(buf: ByteBuffer): Snapshot? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeSnapshot.read(buf)
    }

    override fun allocationSize(value: Snapshot?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeSnapshot.allocationSize(value)
        }
    }

    override fun write(value: Snapshot?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeSnapshot.write(value, buf)
        }
    }
}




public object FfiConverterOptionalTypeTxKind: FfiConverterRustBuffer<TxKind?> {
    override fun read(buf: ByteBuffer): TxKind? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeTxKind.read(buf)
    }

    override fun allocationSize(value: TxKind?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeTxKind.allocationSize(value)
        }
    }

    override fun write(value: TxKind?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeTxKind.write(value, buf)
        }
    }
}




public object FfiConverterSequenceBoolean: FfiConverterRustBuffer<List<kotlin.Boolean>> {
    override fun read(buf: ByteBuffer): List<kotlin.Boolean> {
        val len = buf.getInt()
        return List<kotlin.Boolean>(len) {
            FfiConverterBoolean.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.Boolean>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterBoolean.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.Boolean>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterBoolean.write(it, buf)
        }
    }
}




public object FfiConverterSequenceString: FfiConverterRustBuffer<List<kotlin.String>> {
    override fun read(buf: ByteBuffer): List<kotlin.String> {
        val len = buf.getInt()
        return List<kotlin.String>(len) {
            FfiConverterString.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.String>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterString.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.String>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterString.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeAccount: FfiConverterRustBuffer<List<Account>> {
    override fun read(buf: ByteBuffer): List<Account> {
        val len = buf.getInt()
        return List<Account>(len) {
            FfiConverterTypeAccount.read(buf)
        }
    }

    override fun allocationSize(value: List<Account>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeAccount.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Account>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeAccount.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeImportWallet: FfiConverterRustBuffer<List<ImportWallet>> {
    override fun read(buf: ByteBuffer): List<ImportWallet> {
        val len = buf.getInt()
        return List<ImportWallet>(len) {
            FfiConverterTypeImportWallet.read(buf)
        }
    }

    override fun allocationSize(value: List<ImportWallet>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeImportWallet.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<ImportWallet>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeImportWallet.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeIncome: FfiConverterRustBuffer<List<Income>> {
    override fun read(buf: ByteBuffer): List<Income> {
        val len = buf.getInt()
        return List<Income>(len) {
            FfiConverterTypeIncome.read(buf)
        }
    }

    override fun allocationSize(value: List<Income>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeIncome.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Income>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeIncome.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypePocket: FfiConverterRustBuffer<List<Pocket>> {
    override fun read(buf: ByteBuffer): List<Pocket> {
        val len = buf.getInt()
        return List<Pocket>(len) {
            FfiConverterTypePocket.read(buf)
        }
    }

    override fun allocationSize(value: List<Pocket>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypePocket.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Pocket>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypePocket.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeTx: FfiConverterRustBuffer<List<Tx>> {
    override fun read(buf: ByteBuffer): List<Tx> {
        val len = buf.getInt()
        return List<Tx>(len) {
            FfiConverterTypeTx.read(buf)
        }
    }

    override fun allocationSize(value: List<Tx>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeTx.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Tx>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeTx.write(it, buf)
        }
    }
}


/**
 * The pocket id of money that is in the account but in no pocket.
 */
public actual fun `looseId`(): kotlin.String {
    return FfiConverterString.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_asanee_ffi_fn_func_loose_id(
            uniffiRustCallStatus,
        )
    })
}

public actual fun `qr`(`text`: kotlin.String): Qr? {
    return FfiConverterOptionalTypeQr.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_asanee_ffi_fn_func_qr(
            FfiConverterString.lower(`text`),
            uniffiRustCallStatus,
        )
    })
}


// Async support