package com.roottools.macchanger

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * 單次 su -c 指令的執行結果。
 */
data class ShellResult(
    val command: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int
) {
    val isSuccess: Boolean
        get() = exitCode == 0
}

/**
 * 封裝 Android Root (`su -c`) 指令執行器。
 * 統一在 IO 執行緒執行，並以並行方式讀取 stdout 與 stderr 避免緩衝區阻塞。
 */
object RootShellExecutor {

    suspend fun execute(command: String): ShellResult = withContext(Dispatchers.IO) {
        try {
            val process = ProcessBuilder("su", "-c", command).start()
            val (stdout, stderr) = coroutineScope {
                val outDeferred = async(Dispatchers.IO) {
                    process.inputStream.bufferedReader().use { it.readText() }
                }
                val errDeferred = async(Dispatchers.IO) {
                    process.errorStream.bufferedReader().use { it.readText() }
                }
                outDeferred.await().trim() to errDeferred.await().trim()
            }
            val exitCode = process.waitFor()
            ShellResult(
                command = command,
                stdout = stdout,
                stderr = stderr,
                exitCode = exitCode
            )
        } catch (e: Exception) {
            ShellResult(
                command = command,
                stdout = "",
                stderr = e.message ?: "無法執行 su 指令（裝置可能未 Root）",
                exitCode = -1
            )
        }
    }

    /**
     * 檢查是否具備 Root 權限（exitCode == 0 且輸出包含 uid=0）。
     */
    suspend fun checkRootAccess(): Pair<Boolean, ShellResult> {
        val result = execute("id")
        val granted = result.isSuccess && result.stdout.contains("uid=0")
        return granted to result
    }
}
