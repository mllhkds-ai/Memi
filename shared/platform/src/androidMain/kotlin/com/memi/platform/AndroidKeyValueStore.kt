package com.memi.platform

import android.content.Context

class AndroidKeyValueStore(context: Context) : KeyValueStore {
    private val prefs = context.applicationContext.getSharedPreferences("memi_prefs", Context.MODE_PRIVATE)

    override fun getString(key: String): String? = runCatching {
        prefs.getString(key, null)
    }.getOrElse {
        // 兼容早期/手工写入的非字符串值（例如 boolean），避免整条启动链因为
        // 一个类型不匹配的偏好直接崩掉。
        prefs.all[key]?.toString()
    }

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}
