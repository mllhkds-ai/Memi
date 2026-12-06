package com.memi.android.shizuku

import java.util.concurrent.TimeUnit

/**
 * Shizuku UserService 的实现：以 shell（uid 2000）或 root（uid 0）身份运行。
 *
 * 只允许执行 AndroidCapabilityGateway 传入的固定命令；这个类本身不做任何参数拼接，
 * 也不接受来自模型/用户文本的原始输入。
 */
class MemiShellService : IMemiShell.Stub() {

    override fun exec(command: String): String {
        return try {
            val process = ProcessBuilder(SHELL, "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return "timeout\n$output"
            }
            "${process.exitValue()}\n$output"
        } catch (error: Throwable) {
            "-1\n${error.message.orEmpty()}"
        }
    }

    override fun destroy() {
        // Shizuku 服务端在 unbind/升级时调用；必须主动退出，否则进程会残留。
        System.exit(0)
    }

    private companion object {
        const val SHELL = "/system/bin/sh"
        const val TIMEOUT_SECONDS = 8L
    }
}
