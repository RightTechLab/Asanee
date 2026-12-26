package com.asanee.ffi

actual fun tempDir(): String = System.getProperty("java.io.tmpdir")
