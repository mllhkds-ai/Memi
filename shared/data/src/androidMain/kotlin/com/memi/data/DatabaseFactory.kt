package com.memi.data

import android.content.Context
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.memi.data.db.MemiDatabase

fun createMemiDatabase(context: Context): MemiDatabase =
    MemiDatabase(AndroidSqliteDriver(MemiDatabase.Schema, context.applicationContext, "memi.db"))
