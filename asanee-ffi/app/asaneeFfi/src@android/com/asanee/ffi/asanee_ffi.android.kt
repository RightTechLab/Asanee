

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

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import android.os.Build
import androidx.annotation.RequiresApi


internal typealias Pointer = com.sun.jna.Pointer
internal val NullPointer: Pointer? = com.sun.jna.Pointer.NULL
internal fun Pointer.toLong(): Long = Pointer.nativeValue(this)
internal fun kotlin.Long.toPointer() = com.sun.jna.Pointer(this)


@kotlin.jvm.JvmInline
public value class ByteBuffer(private val inner: java.nio.ByteBuffer) {
    init {
        inner.order(java.nio.ByteOrder.BIG_ENDIAN)
    }

    public fun internal(): java.nio.ByteBuffer = inner

    public fun limit(): Int = inner.limit()

    public fun position(): Int = inner.position()

    public fun hasRemaining(): Boolean = inner.hasRemaining()

    public fun get(): Byte = inner.get()

    public fun get(bytesToRead: Int): ByteArray = ByteArray(bytesToRead).apply(inner::get)

    public fun getShort(): Short = inner.getShort()

    public fun getInt(): Int = inner.getInt()

    public fun getLong(): Long = inner.getLong()

    public fun getFloat(): Float = inner.getFloat()

    public fun getDouble(): Double = inner.getDouble()

    public fun put(value: Byte) {
        inner.put(value)
    }

    public fun put(src: ByteArray) {
        inner.put(src)
    }

    public fun putShort(value: Short) {
        inner.putShort(value)
    }

    public fun putInt(value: Int) {
        inner.putInt(value)
    }

    public fun putLong(value: Long) {
        inner.putLong(value)
    }

    public fun putFloat(value: Float) {
        inner.putFloat(value)
    }

    public fun putDouble(value: Double) {
        inner.putDouble(value)
    }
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

@Structure.FieldOrder("capacity", "len", "data")
public open class RustBufferStruct(
    // Note: `capacity` and `len` are actually `ULong` values, but JVM only supports signed values.
    // When dealing with these fields, make sure to call `toULong()`.
    @JvmField public var capacity: Long,
    @JvmField public var len: Long,
    @JvmField public var data: Pointer?,
) : Structure() {
    public constructor(): this(0.toLong(), 0.toLong(), null)

    public class ByValue(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByValue {
        public constructor(): this(0.toLong(), 0.toLong(), null)
    }

    /**
     * The equivalent of the `*mut RustBuffer` type.
     * Required for callbacks taking in an out pointer.
     *
     * Size is the sum of all values in the struct.
     */
    public class ByReference(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByReference {
        public constructor(): this(0.toLong(), 0.toLong(), null)
    }
}

public typealias RustBuffer = RustBufferStruct
public typealias RustBufferByValue = RustBufferStruct.ByValue

internal fun RustBuffer.asByteBuffer(): ByteBuffer? {
    require(this.len <= Int.MAX_VALUE) {
        val length = this.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(data?.getByteBuffer(0L, this.len) ?: return null)
}

internal fun RustBufferByValue.asByteBuffer(): ByteBuffer? {
    require(this.len <= Int.MAX_VALUE) {
        val length = this.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(data?.getByteBuffer(0L, this.len) ?: return null)
}

// This is a helper for safely passing byte references into the rust code.
// It's not actually used at the moment, because there aren't many things that you
// can take a direct pointer to in the JVM, and if we're going to copy something
// then we might as well copy it into a `RustBuffer`. But it's here for API
// completeness.

@Structure.FieldOrder("len", "data")
internal open class ForeignBytesStruct : Structure() {
    @JvmField var len: Int = 0
    @JvmField var data: Pointer? = null

    internal class ByValue : ForeignBytes(), Structure.ByValue
}
internal typealias ForeignBytes = ForeignBytesStruct
internal typealias ForeignBytesByValue = ForeignBytesStruct.ByValue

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

@Structure.FieldOrder("code", "errorBuf")
internal open class UniffiRustCallStatusStruct(
    @JvmField public var code: Byte,
    @JvmField public var errorBuf: RustBufferByValue,
) : Structure() {
    internal constructor(): this(0.toByte(), RustBufferByValue())

    internal class ByValue(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByValue {
        internal constructor(): this(0.toByte(), RustBufferByValue())
    }
    internal class ByReference(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByReference {
        internal constructor(): this(0.toByte(), RustBufferByValue())
    }
}

internal typealias UniffiRustCallStatus = UniffiRustCallStatusStruct.ByReference
internal typealias UniffiRustCallStatusByValue = UniffiRustCallStatusStruct.ByValue

internal object UniffiRustCallStatusHelper {
    internal fun allocValue() = UniffiRustCallStatusByValue()
    internal fun <U> withReference(block: (UniffiRustCallStatus) -> U): U {
        val status = UniffiRustCallStatus()
        return block(status)
    }
}

internal class UniffiHandleMap<T: Any> {
    private val map = java.util.concurrent.ConcurrentHashMap<Long, T>()
    private val counter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    internal val size: Int
        get() = map.size

    // Insert a new object into the handle map and get a handle for it
    internal fun insert(obj: T): Long {
        val handle = counter.getAndAdd(1)
        map[handle] = obj
        return handle
    }

    // Get an object from the handle map
    internal fun get(handle: Long): T {
        return map[handle] ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    // Remove an entry from the handlemap and get the Kotlin object back
    internal fun remove(handle: Long): T {
        return map.remove(handle) ?: throw InternalException("UniffiHandleMap.remove: Invalid handle")
    }
}

internal typealias ByteByReference = com.sun.jna.ptr.ByteByReference
internal typealias DoubleByReference = com.sun.jna.ptr.DoubleByReference
internal typealias FloatByReference = com.sun.jna.ptr.FloatByReference
internal typealias IntByReference = com.sun.jna.ptr.IntByReference
internal typealias LongByReference = com.sun.jna.ptr.LongByReference
internal typealias PointerByReference = com.sun.jna.ptr.PointerByReference
internal typealias ShortByReference = com.sun.jna.ptr.ShortByReference

// Contains loading, initialization code,
// and the FFI Function declarations in a com.sun.jna.Library.

// Define FFI callback types
internal interface UniffiRustFutureContinuationCallback: com.sun.jna.Callback {
    public fun callback(`data`: Long,`pollResult`: Byte,)
}
internal interface UniffiForeignFutureFree: com.sun.jna.Callback {
    public fun callback(`handle`: Long,)
}
internal interface UniffiCallbackInterfaceFree: com.sun.jna.Callback {
    public fun callback(`handle`: Long,)
}
@Structure.FieldOrder("handle", "free")
internal open class UniffiForeignFutureStruct(
    @JvmField public var `handle`: Long,
    @JvmField public var `free`: UniffiForeignFutureFree?,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `handle` = 0.toLong(),
        
        `free` = null,
        
    )

    internal class UniffiByValue(
        `handle`: Long,
        `free`: UniffiForeignFutureFree?,
    ): UniffiForeignFuture(`handle`,`free`,), Structure.ByValue
}

internal typealias UniffiForeignFuture = UniffiForeignFutureStruct

internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFuture) {
    `handle` = other.`handle`
    `free` = other.`free`
}
internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFutureUniffiByValue) {
    `handle` = other.`handle`
    `free` = other.`free`
}

internal typealias UniffiForeignFutureUniffiByValue = UniffiForeignFutureStruct.UniffiByValue
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU8Struct(
    @JvmField public var `returnValue`: Byte,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toByte(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Byte,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU8(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU8 = UniffiForeignFutureStructU8Struct

internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU8UniffiByValue = UniffiForeignFutureStructU8Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU8: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI8Struct(
    @JvmField public var `returnValue`: Byte,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toByte(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Byte,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI8(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI8 = UniffiForeignFutureStructI8Struct

internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI8UniffiByValue = UniffiForeignFutureStructI8Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI8: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU16Struct(
    @JvmField public var `returnValue`: Short,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toShort(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Short,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU16(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU16 = UniffiForeignFutureStructU16Struct

internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU16UniffiByValue = UniffiForeignFutureStructU16Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU16: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI16Struct(
    @JvmField public var `returnValue`: Short,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toShort(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Short,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI16(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI16 = UniffiForeignFutureStructI16Struct

internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI16UniffiByValue = UniffiForeignFutureStructI16Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI16: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU32Struct(
    @JvmField public var `returnValue`: Int,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Int,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU32 = UniffiForeignFutureStructU32Struct

internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU32UniffiByValue = UniffiForeignFutureStructU32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU32: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI32Struct(
    @JvmField public var `returnValue`: Int,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Int,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI32 = UniffiForeignFutureStructI32Struct

internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI32UniffiByValue = UniffiForeignFutureStructI32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI32: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU64Struct(
    @JvmField public var `returnValue`: Long,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toLong(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Long,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU64 = UniffiForeignFutureStructU64Struct

internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU64UniffiByValue = UniffiForeignFutureStructU64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU64: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI64Struct(
    @JvmField public var `returnValue`: Long,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toLong(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Long,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI64 = UniffiForeignFutureStructI64Struct

internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI64UniffiByValue = UniffiForeignFutureStructI64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI64: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF32Struct(
    @JvmField public var `returnValue`: Float,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.0f,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Float,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructF32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructF32 = UniffiForeignFutureStructF32Struct

internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF32UniffiByValue = UniffiForeignFutureStructF32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteF32: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF64Struct(
    @JvmField public var `returnValue`: Double,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Double,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructF64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructF64 = UniffiForeignFutureStructF64Struct

internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF64UniffiByValue = UniffiForeignFutureStructF64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteF64: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructPointerStruct(
    @JvmField public var `returnValue`: Pointer?,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = NullPointer,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Pointer?,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructPointer(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructPointer = UniffiForeignFutureStructPointerStruct

internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointerUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructPointerUniffiByValue = UniffiForeignFutureStructPointerStruct.UniffiByValue
internal interface UniffiForeignFutureCompletePointer: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructPointerUniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructRustBufferStruct(
    @JvmField public var `returnValue`: RustBufferByValue,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = RustBufferHelper.allocValue(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: RustBufferByValue,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructRustBuffer(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructRustBuffer = UniffiForeignFutureStructRustBufferStruct

internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBuffer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBufferUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructRustBufferUniffiByValue = UniffiForeignFutureStructRustBufferStruct.UniffiByValue
internal interface UniffiForeignFutureCompleteRustBuffer: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructRustBufferUniffiByValue,)
}
@Structure.FieldOrder("callStatus")
internal open class UniffiForeignFutureStructVoidStruct(
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructVoid(`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructVoid = UniffiForeignFutureStructVoidStruct

internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoid) {
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoidUniffiByValue) {
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructVoidUniffiByValue = UniffiForeignFutureStructVoidStruct.UniffiByValue
internal interface UniffiForeignFutureCompleteVoid: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructVoidUniffiByValue,)
}
internal interface UniffiCallbackInterfaceSecretStoreMethod0: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`key`: RustBufferByValue,`value`: RustBufferByValue,`uniffiOutReturn`: Pointer,uniffiCallStatus: UniffiRustCallStatus,)
}
internal interface UniffiCallbackInterfaceSecretStoreMethod1: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`key`: RustBufferByValue,`uniffiOutReturn`: RustBuffer,uniffiCallStatus: UniffiRustCallStatus,)
}
internal interface UniffiCallbackInterfaceSecretStoreMethod2: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`key`: RustBufferByValue,`uniffiOutReturn`: Pointer,uniffiCallStatus: UniffiRustCallStatus,)
}
@Structure.FieldOrder("put", "get", "remove", "uniffiFree")
internal open class UniffiVTableCallbackInterfaceSecretStoreStruct(
    @JvmField public var `put`: UniffiCallbackInterfaceSecretStoreMethod0?,
    @JvmField public var `get`: UniffiCallbackInterfaceSecretStoreMethod1?,
    @JvmField public var `remove`: UniffiCallbackInterfaceSecretStoreMethod2?,
    @JvmField public var `uniffiFree`: UniffiCallbackInterfaceFree?,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `put` = null,
        
        `get` = null,
        
        `remove` = null,
        
        `uniffiFree` = null,
        
    )

    internal class UniffiByValue(
        `put`: UniffiCallbackInterfaceSecretStoreMethod0?,
        `get`: UniffiCallbackInterfaceSecretStoreMethod1?,
        `remove`: UniffiCallbackInterfaceSecretStoreMethod2?,
        `uniffiFree`: UniffiCallbackInterfaceFree?,
    ): UniffiVTableCallbackInterfaceSecretStore(`put`,`get`,`remove`,`uniffiFree`,), Structure.ByValue
}

internal typealias UniffiVTableCallbackInterfaceSecretStore = UniffiVTableCallbackInterfaceSecretStoreStruct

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

internal typealias UniffiVTableCallbackInterfaceSecretStoreUniffiByValue = UniffiVTableCallbackInterfaceSecretStoreStruct.UniffiByValue













































































































































@Synchronized
private fun findLibraryName(componentName: String): String {
    val libOverride = System.getProperty("uniffi.component.$componentName.libraryOverride")
    if (libOverride != null) {
        return libOverride
    }
    return "asanee_ffi"
}

// For large crates we prevent `MethodTooLargeException` (see #2340)
// N.B. the name of the extension is very misleading, since it is 
// rather `InterfaceTooLargeException`, caused by too many methods 
// in the interface for large crates.
//
// By splitting the otherwise huge interface into two parts
// * UniffiLib 
// * IntegrityCheckingUniffiLib (this)
// we allow for ~2x as many methods in the UniffiLib interface.
// 
// The `ffi_uniffi_contract_version` method and all checksum methods are put 
// into `IntegrityCheckingUniffiLib` and these methods are called only once,
// when the library is loaded.
internal object IntegrityCheckingUniffiLib : Library {
    init {
        Native.register(IntegrityCheckingUniffiLib::class.java, findLibraryName("asanee_ffi"))
        uniffiCheckContractApiVersion()
        uniffiCheckApiChecksums()
    }

    private fun uniffiCheckContractApiVersion() {
        // Get the bindings contract version from our ComponentInterface
        val bindingsContractVersion = 29
        // Get the scaffolding contract version by calling the into the dylib
        val scaffoldingContractVersion = ffi_asanee_ffi_uniffi_contract_version()
        if (bindingsContractVersion != scaffoldingContractVersion) {
            throw RuntimeException("UniFFI contract version mismatch: try cleaning and rebuilding your project")
        }
    }
    private fun uniffiCheckApiChecksums() {
        if (uniffi_asanee_ffi_checksum_func_loose_id() != 27785.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_func_qr() != 56118.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_accounts() != 52226.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_activate() != 33121.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_address_qr_text() != 47482.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_btc_thb() != 16942.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_cancel_login() != 13552.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_check_address_name() != 48474.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_check_server() != 51193.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_connect_nwc() != 33198.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_create_pocket() != 62917.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_delete_pocket() != 19738.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_disconnect() != 41813.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_finish_import() != 26813.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_history() != 11337.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_import_preview() != 27537.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_invoice_paid() != 28176.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_login() != 49932.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_look_for_income() != 918.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_make_invoice() != 10085.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_move_sats() != 57623.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_note() != 30725.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_pay() != 21599.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_prefs() != 38754.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_quote() != 38896.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_read_payee() != 60732.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_recheck() != 48451.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_refresh() != 54458.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_renew_nwc() != 43662.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_renew_session() != 57426.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_set_prefs() != 42882.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_snapshot() != 49658.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_submit_code() != 7601.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_update_pocket() != 14829.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_asanee_use_token() != 8723.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_secretstore_put() != 14994.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_secretstore_get() != 53509.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_method_secretstore_remove() != 45963.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_asanee_ffi_checksum_constructor_asanee_open() != 42771.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
    }

    // Integrity check functions only
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_func_loose_id(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_func_qr(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_accounts(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_activate(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_address_qr_text(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_btc_thb(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_cancel_login(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_check_address_name(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_check_server(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_connect_nwc(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_create_pocket(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_delete_pocket(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_disconnect(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_finish_import(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_history(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_import_preview(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_invoice_paid(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_login(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_look_for_income(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_make_invoice(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_move_sats(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_note(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_pay(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_prefs(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_quote(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_read_payee(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_recheck(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_refresh(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_renew_nwc(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_renew_session(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_set_prefs(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_snapshot(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_submit_code(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_update_pocket(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_asanee_use_token(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_secretstore_put(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_secretstore_get(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_method_secretstore_remove(
    ): Short
    @JvmStatic
    external fun uniffi_asanee_ffi_checksum_constructor_asanee_open(
    ): Short
    @JvmStatic
    external fun ffi_asanee_ffi_uniffi_contract_version(
    ): Int
}

// A JNA Library to expose the extern-C FFI definitions.
// This is an implementation detail which will be called internally by the public API.
internal object UniffiLib : Library {

    init {
        IntegrityCheckingUniffiLib
        Native.register(UniffiLib::class.java, findLibraryName("asanee_ffi"))
        // No need to check the contract version and checksums, since 
        // we already did that with `IntegrityCheckingUniffiLib` above.
        uniffiCallbackInterfaceSecretStore.register(this)
    }
    // The Cleaner for the whole library
    internal val CLEANER: UniffiCleaner by lazy {
        UniffiCleaner.create()
    }
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_clone_asanee(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_free_asanee(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_constructor_asanee_open(
        `dbPath`: RustBufferByValue,
        `secrets`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_accounts(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_activate(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_address_qr_text(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_btc_thb(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_cancel_login(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_check_address_name(
        `ptr`: Pointer?,
        `name`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_check_server(
        `ptr`: Pointer?,
        `address`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_connect_nwc(
        `ptr`: Pointer?,
        `link`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_create_pocket(
        `ptr`: Pointer?,
        `draft`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_delete_pocket(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_disconnect(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_finish_import(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `walletIds`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_history(
        `ptr`: Pointer?,
        `filter`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_import_preview(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_invoice_paid(
        `ptr`: Pointer?,
        `paymentHash`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_login(
        `ptr`: Pointer?,
        `server`: RustBufferByValue,
        `username`: RustBufferByValue,
        `password`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_look_for_income(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_make_invoice(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        `amount`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_move_sats(
        `ptr`: Pointer?,
        `from`: RustBufferByValue,
        `to`: RustBufferByValue,
        `amount`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_note(
        `ptr`: Pointer?,
        `what`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_pay(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `amount`: Long,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_prefs(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_quote(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `amount`: Long,
        `pocketId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_read_payee(
        `ptr`: Pointer?,
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_recheck(
        `ptr`: Pointer?,
        `txId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_refresh(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_renew_nwc(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        `link`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_renew_session(
        `ptr`: Pointer?,
        `accountId`: RustBufferByValue,
        `ticket`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_set_prefs(
        `ptr`: Pointer?,
        `prefs`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_snapshot(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_submit_code(
        `ptr`: Pointer?,
        `ticket`: RustBufferByValue,
        `code`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_update_pocket(
        `ptr`: Pointer?,
        `pocketId`: RustBufferByValue,
        `draft`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_asanee_use_token(
        `ptr`: Pointer?,
        `server`: RustBufferByValue,
        `token`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_clone_secretstore(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_free_secretstore(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_init_callback_vtable_secretstore(
        `vtable`: UniffiVTableCallbackInterfaceSecretStore,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_secretstore_put(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        `value`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_secretstore_get(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_method_secretstore_remove(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_func_loose_id(
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_asanee_ffi_fn_func_qr(
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_asanee_ffi_rustbuffer_alloc(
        `size`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_asanee_ffi_rustbuffer_from_bytes(
        `bytes`: ForeignBytesByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_asanee_ffi_rustbuffer_free(
        `buf`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rustbuffer_reserve(
        `buf`: RustBufferByValue,
        `additional`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_u8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_u8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_u8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_u8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_i8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_i8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_i8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_i8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_u16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_u16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_u16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_u16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_i16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_i16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_i16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_i16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_u32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_u32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_u32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_u32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_i32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_i32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_i32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_i32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_u64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_u64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_u64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_u64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_i64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_i64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_i64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_i64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_f32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_f32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_f32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_f32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Float
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_f64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_f64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_f64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_f64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_pointer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_pointer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_pointer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_pointer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_rust_buffer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_rust_buffer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_rust_buffer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_rust_buffer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_poll_void(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_cancel_void(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_free_void(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_asanee_ffi_rust_future_complete_void(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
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
// The fallback Jna cleaner, which is available for both Android, and the JVM.
private class UniffiJnaCleaner : UniffiCleaner {
    private val cleaner = com.sun.jna.internal.Cleaner.getCleaner()

    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        UniffiJnaCleanable(cleaner.register(resource, UniffiCleanerAction(disposable)))
}

private class UniffiJnaCleanable(
    private val cleanable: com.sun.jna.internal.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private class UniffiCleanerAction(private val disposable: Disposable): Runnable {
    override fun run() {
        disposable.destroy()
    }
}

// The SystemCleaner, available from API Level 33.
// Some API Level 33 OSes do not support using it, so we require API Level 34.
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleaner : UniffiCleaner {
    private val cleaner = android.system.SystemCleaner.cleaner()

    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        AndroidSystemCleanable(cleaner.register(resource, UniffiCleanerAction(disposable)))
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleanable(
    private val cleanable: java.lang.ref.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private fun UniffiCleaner.Companion.create(): UniffiCleaner {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        try {
            return AndroidSystemCleaner()
        } catch (_: IllegalAccessError) {
            // (For Compose preview) Fallback to UniffiJnaCleaner if AndroidSystemCleaner is
            // unavailable, even for API level 34 or higher.
        }
    }
    return UniffiJnaCleaner()
}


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
    internal object `put`: UniffiCallbackInterfaceSecretStoreMethod0 {
        override fun callback (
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
    }
    internal object `get`: UniffiCallbackInterfaceSecretStoreMethod1 {
        override fun callback (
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
    }
    internal object `remove`: UniffiCallbackInterfaceSecretStoreMethod2 {
        override fun callback (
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
    }
    internal object uniffiFree: UniffiCallbackInterfaceFree {
        override fun callback(handle: Long) {
            FfiConverterTypeSecretStore.handleMap.remove(handle)
        }
    }

    internal val vtable = UniffiVTableCallbackInterfaceSecretStore(
        `put`,
        `get`,
        `remove`,
        uniffiFree,
    )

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