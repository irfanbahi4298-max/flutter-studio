package com.example.lsp

import com.example.core.EnvironmentConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DartLspClient(private val envConfig: EnvironmentConfig) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestId = AtomicInteger(1)
    private val pendingRequests = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val documentVersions = ConcurrentHashMap<String, Int>()

    private var process: Process? = null
    private var stdinStream: OutputStream? = null
    private var readerJob: Job? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _diagnosticsByFile = MutableStateFlow<Map<String, List<LspDiagnostic>>>(emptyMap())
    val diagnosticsByFile: StateFlow<Map<String, List<LspDiagnostic>>> = _diagnosticsByFile.asStateFlow()

    private val _allDiagnostics = MutableStateFlow<List<LspDiagnostic>>(emptyList())
    val allDiagnostics: StateFlow<List<LspDiagnostic>> = _allDiagnostics.asStateFlow()

    suspend fun start(projectRoot: File): Boolean = withContext(Dispatchers.IO) {
        stop()
        val dartBin = envConfig.resolveDartBinary() ?: return@withContext false
        if (!dartBin.exists()) return@withContext false

        try {
            try {
                android.system.Os.chmod(dartBin.absolutePath, 0b111_101_101)
            } catch (_: Throwable) {
                dartBin.setExecutable(true, false)
            }
            val useProot = envConfig.isProotEnvironmentReady()
            val (command, baseEnv) = if (useProot) {
                val containerDart = envConfig.toContainerPath(dartBin)
                val guestCmd = listOf(containerDart, "language-server", "--protocol=lsp", "--client-id=flutter-studio")
                envConfig.buildProotCommand(
                    guestCommand = guestCmd,
                    workingDir = projectRoot,
                    asRoot = !envConfig.isDeveloperUserReady()
                ) to envConfig.buildHostProotEnvironmentMap()
            } else {
                val head = ByteArray(4)
                val isElf = try {
                    dartBin.inputStream().use { it.read(head) == 4 } &&
                        head[0] == 0x7f.toByte() &&
                        head[1] == 'E'.code.toByte() &&
                        head[2] == 'L'.code.toByte() &&
                        head[3] == 'F'.code.toByte()
                } catch (_: Throwable) {
                    true
                }
                val cmd = if (isElf) {
                    listOf(dartBin.absolutePath, "language-server", "--protocol=lsp", "--client-id=flutter-studio")
                } else {
                    listOf(envConfig.resolveShellBinary(), dartBin.absolutePath, "language-server", "--protocol=lsp", "--client-id=flutter-studio")
                }
                cmd to envConfig.buildEnvironmentMap()
            }
            val pb = ProcessBuilder(command).apply {
                directory(projectRoot)
                environment().putAll(baseEnv)
                redirectErrorStream(false)
            }
            val proc = pb.start()
            process = proc
            stdinStream = proc.outputStream

            readerJob = scope.launch {
                readLoop(BufferedInputStream(proc.inputStream))
            }

            val rootUri = toLspUri(projectRoot)
            val initParams = JSONObject().apply {
                put("processId", android.os.Process.myPid())
                put("rootUri", rootUri)
                put("workspaceFolders", JSONArray().apply {
                    put(JSONObject().apply {
                        put("uri", rootUri)
                        put("name", projectRoot.name)
                    })
                })
                put("capabilities", JSONObject().apply {
                    put("textDocument", JSONObject().apply {
                        put("completion", JSONObject().apply {
                            put("completionItem", JSONObject().apply {
                                put("snippetSupport", false)
                            })
                        })
                        put("publishDiagnostics", JSONObject().apply {
                            put("relatedInformation", true)
                        })
                        put("formatting", JSONObject().apply {
                            put("dynamicRegistration", false)
                        })
                    })
                })
            }

            val response = sendRequest("initialize", initParams, timeoutMs = 8000L)
            if (response != null) {
                sendNotification("initialized", JSONObject())
                _isConnected.value = true
                true
            } else {
                stop()
                false
            }
        } catch (_: Exception) {
            stop()
            false
        }
    }

    suspend fun didOpen(file: File, text: String) {
        if (!_isConnected.value) return
        val uri = toLspUri(file)
        documentVersions[uri] = 1
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply {
                put("uri", uri)
                put("languageId", "dart")
                put("version", 1)
                put("text", text)
            })
        }
        sendNotification("textDocument/didOpen", params)
    }

    suspend fun didChange(file: File, text: String) {
        if (!_isConnected.value) return
        val uri = toLspUri(file)
        val nextVersion = (documentVersions[uri] ?: 0) + 1
        documentVersions[uri] = nextVersion
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply {
                put("uri", uri)
                put("version", nextVersion)
            })
            put("contentChanges", JSONArray().apply {
                put(JSONObject().apply {
                    put("text", text)
                })
            })
        }
        sendNotification("textDocument/didChange", params)
    }

    suspend fun didSave(file: File, text: String) {
        if (!_isConnected.value) return
        val uri = toLspUri(file)
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply {
                put("uri", uri)
            })
            put("text", text)
        }
        sendNotification("textDocument/didSave", params)
    }

    suspend fun requestCompletions(file: File, line: Int, column: Int): List<LspCompletionItem> {
        if (!_isConnected.value) return emptyList()
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply {
                put("uri", toLspUri(file))
            })
            put("position", JSONObject().apply {
                put("line", line)
                put("character", column)
            })
        }
        val response = sendRequest("textDocument/completion", params, timeoutMs = 1500L)
            ?: return emptyList()
        val result = response.opt("result") ?: return emptyList()
        val itemsArray = when (result) {
            is JSONArray -> result
            is JSONObject -> result.optJSONArray("items") ?: JSONArray()
            else -> JSONArray()
        }
        return buildList {
            val count = minOf(itemsArray.length(), 40)
            for (i in 0 until count) {
                val item = itemsArray.optJSONObject(i) ?: continue
                val label = item.optString("label")
                if (label.isBlank()) continue
                val detail = item.optString("detail", "")
                val insertText = item.optString("insertText", "").ifBlank { label }
                val kind = item.optInt("kind", 1)
                add(LspCompletionItem(label = label, detail = detail, insertText = insertText, kind = kind))
            }
        }
    }

    suspend fun formatDocument(file: File): List<LspTextEdit> {
        if (!_isConnected.value) return emptyList()
        val params = JSONObject().apply {
            put("textDocument", JSONObject().apply {
                put("uri", toLspUri(file))
            })
            put("options", JSONObject().apply {
                put("tabSize", 2)
                put("insertSpaces", true)
            })
        }
        val response = sendRequest("textDocument/formatting", params, timeoutMs = 2500L)
            ?: return emptyList()
        val editsArray = response.optJSONArray("result") ?: return emptyList()
        return buildList {
            for (i in 0 until editsArray.length()) {
                val edit = editsArray.optJSONObject(i) ?: continue
                val range = edit.optJSONObject("range") ?: continue
                val start = range.optJSONObject("start") ?: continue
                val end = range.optJSONObject("end") ?: continue
                add(
                    LspTextEdit(
                        startLine = start.optInt("line"),
                        startColumn = start.optInt("character"),
                        endLine = end.optInt("line"),
                        endColumn = end.optInt("character"),
                        newText = edit.optString("newText", "")
                    )
                )
            }
        }
    }

    fun stop() {
        _isConnected.value = false
        readerJob?.cancel()
        readerJob = null
        pendingRequests.values.forEach { it.cancel() }
        pendingRequests.clear()
        documentVersions.clear()
        try {
            stdinStream?.close()
        } catch (_: Exception) {
        }
        try {
            process?.destroyForcibly()
        } catch (_: Exception) {
        }
        process = null
        stdinStream = null
        _diagnosticsByFile.value = emptyMap()
        _allDiagnostics.value = emptyList()
    }

    private suspend fun sendRequest(
        method: String,
        params: JSONObject,
        timeoutMs: Long
    ): JSONObject? {
        val id = requestId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject>()
        pendingRequests[id] = deferred

        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        if (!writeFrame(payload)) {
            pendingRequests.remove(id)
            return null
        }

        val res = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pendingRequests.remove(id)
        return res
    }

    private suspend fun sendNotification(method: String, params: JSONObject) {
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", params)
        }
        writeFrame(payload)
    }

    private suspend fun writeFrame(json: JSONObject): Boolean = withContext(Dispatchers.IO) {
        val out = stdinStream ?: return@withContext false
        try {
            val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
            val header = "Content-Length: ${bytes.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
            synchronized(out) {
                out.write(header)
                out.write(bytes)
                out.flush()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun readLoop(input: BufferedInputStream) {
        try {
            while (true) {
                val headers = readHeaders(input) ?: break
                val contentLength = headers["content-length"]?.toIntOrNull() ?: continue
                if (contentLength <= 0) continue

                val bodyBytes = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val read = input.read(bodyBytes, offset, contentLength - offset)
                    if (read == -1) return
                    offset += read
                }
                val jsonText = String(bodyBytes, StandardCharsets.UTF_8)
                handleMessage(JSONObject(jsonText))
            }
        } catch (_: Exception) {
            _isConnected.value = false
        }
    }

    private fun readHeaders(input: BufferedInputStream): Map<String, String>? {
        val map = mutableMapOf<String, String>()
        val lineBuffer = ByteArrayOutputStream()
        while (true) {
            lineBuffer.reset()
            var prev = -1
            while (true) {
                val b = input.read()
                if (b == -1) return null
                if (b == '\n'.code && prev == '\r'.code) {
                    break
                }
                if (b != '\r'.code && b != '\n'.code) {
                    lineBuffer.write(b)
                }
                prev = b
            }
            val line = lineBuffer.toString("US-ASCII").trim()
            if (line.isEmpty()) {
                return if (map.isNotEmpty()) map else continue
            }
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                map[key] = value
            }
        }
    }

    private fun handleMessage(msg: JSONObject) {
        if (msg.has("id") && !msg.isNull("id")) {
            val id = msg.optInt("id", -1)
            pendingRequests[id]?.complete(msg)
            return
        }
        val method = msg.optString("method")
        if (method == "textDocument/publishDiagnostics") {
            val params = msg.optJSONObject("params") ?: return
            val uriString = params.optString("uri")
            val filePath = fromLspUri(uriString)
            val diagArray = params.optJSONArray("diagnostics") ?: JSONArray()
            val list = buildList {
                for (i in 0 until diagArray.length()) {
                    val item = diagArray.optJSONObject(i) ?: continue
                    val range = item.optJSONObject("range") ?: continue
                    val start = range.optJSONObject("start") ?: continue
                    val end = range.optJSONObject("end") ?: continue
                    val sev = when (item.optInt("severity", 1)) {
                        1 -> DiagnosticSeverity.ERROR
                        2 -> DiagnosticSeverity.WARNING
                        else -> DiagnosticSeverity.INFO
                    }
                    add(
                        LspDiagnostic(
                            filePath = filePath,
                            startLine = start.optInt("line"),
                            startColumn = start.optInt("character"),
                            endLine = end.optInt("line"),
                            endColumn = end.optInt("character"),
                            severity = sev,
                            message = item.optString("message"),
                            code = item.optString("code", "").ifBlank { null }
                        )
                    )
                }
            }
            _diagnosticsByFile.update { current ->
                val next = current.toMutableMap()
                if (list.isEmpty()) next.remove(filePath) else next[filePath] = list
                _allDiagnostics.value = next.values.flatten()
                    .sortedWith(compareBy<LspDiagnostic> { it.severity.ordinal }.thenBy { it.filePath }.thenBy { it.startLine })
                next
            }
        }
    }

    private fun toLspUri(file: File): String {
        return if (envConfig.isProotEnvironmentReady()) {
            val containerPath = envConfig.toContainerPath(file)
            File(containerPath).toURI().toString()
        } else {
            file.toURI().toString()
        }
    }

    private fun fromLspUri(uriString: String): String {
        val rawPath = try {
            File(URI(uriString)).absolutePath
        } catch (_: Exception) {
            uriString.removePrefix("file://")
        }
        return if (envConfig.isProotEnvironmentReady()) {
            envConfig.toHostFile(rawPath).absolutePath
        } else {
            rawPath
        }
    }
}
