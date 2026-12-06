package com.memi.platform

/**
 * 平台能力边界。接口化而非 expect/actual，便于 Koin 注入与测试替换，
 * 后续 iOS 只需提供 Keychain / NSUserDefaults 实现。
 */
interface KeyValueStore {
    fun getString(key: String): String?

    fun putString(key: String, value: String)

    fun remove(key: String)
}

interface SecureStorage {
    fun get(key: String): String?

    fun put(key: String, value: String)

    fun remove(key: String)
}
