package com.asanee.ffi

import platform.Foundation.NSTemporaryDirectory

actual fun tempDir(): String = NSTemporaryDirectory().trimEnd('/')
