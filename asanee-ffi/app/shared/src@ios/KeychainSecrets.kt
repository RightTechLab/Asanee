package com.asanee.app

import com.asanee.ffi.SecretStore
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/** Secrets in the iOS Keychain, readable after the first unlock and never leaving this device. */
@OptIn(ExperimentalForeignApi::class)
class KeychainSecrets(private val service: String = "com.krittakrub.asanee") : SecretStore {
    private fun query(key: String?, fill: (CFMutableDictionaryRef?, (Any) -> CFTypeRef?) -> Unit): CFMutableDictionaryRef? {
        val retained = mutableListOf<CFTypeRef?>()
        val bridge = { value: Any -> CFBridgingRetain(value).also { retained += it } }
        val d = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(d, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(d, kSecAttrService, bridge(service))
        if (key != null) CFDictionaryAddValue(d, kSecAttrAccount, bridge(key))
        fill(d, bridge)
        retained.forEach { CFRelease(it) }
        return d
    }

    override fun put(key: String, value: String) {
        val data = (value as NSString).dataUsingEncoding(NSUTF8StringEncoding)!!
        val add = query(key) { d, bridge ->
            CFDictionaryAddValue(d, kSecValueData, bridge(data))
            CFDictionaryAddValue(d, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        }
        var status = SecItemAdd(add, null)
        CFRelease(add)
        if (status == errSecDuplicateItem) {
            val match = query(key) { _, _ -> }
            val attrs = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
            val retainedData = CFBridgingRetain(data)
            CFDictionaryAddValue(attrs, kSecValueData, retainedData)
            CFDictionaryAddValue(attrs, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            status = SecItemUpdate(match, attrs)
            CFRelease(retainedData)
            CFRelease(attrs)
            CFRelease(match)
        }
        check(status == errSecSuccess) { "Keychain refused to store $key (OSStatus $status)" }
    }

    override fun remove(key: String) = delete(key)

    /** iOS keeps these when the app is deleted, so a new install starts by dropping what the last one left. */
    fun removeAll() = delete(null)

    private fun delete(key: String?) {
        val q = query(key) { _, _ -> }
        val status = SecItemDelete(q)
        CFRelease(q)
        check(status == errSecSuccess || status == errSecItemNotFound) { "Keychain refused to delete (OSStatus $status)" }
    }

    override fun get(key: String): String? = memScoped {
        val q = query(key) { d, _ ->
            CFDictionaryAddValue(d, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(d, kSecMatchLimit, kSecMatchLimitOne)
        }
        val out = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(q, out.ptr)
        CFRelease(q)
        if (status != errSecSuccess) return@memScoped null
        val data = CFBridgingRelease(out.value) as NSData
        NSString.create(data = data, encoding = NSUTF8StringEncoding) as String?
    }
}
