package com.example.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.example.core.EnvironmentConfig
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File

class TerminalManager(
    private val context: Context,
    private val envConfig: EnvironmentConfig
) {
    private var activeSession: TerminalSession? = null
    private var attachedView: TerminalView? = null
    private var ctrlArmed = false
    private var altArmed = false

    fun getOrCreateSession(
        workingDirectory: File,
        onSessionUpdated: () -> Unit,
        onSessionEnded: () -> Unit
    ): TerminalSession {
        activeSession?.let { existing ->
            if (existing.isRunning) return existing
        }
        envConfig.writeShellProfile()

        val safeHostCwd = if (workingDirectory.exists() && workingDirectory.isDirectory) {
            workingDirectory
        } else {
            envConfig.homeDir
        }

        val (executable, args, envArray) = if (envConfig.isProotEnvironmentReady()) {
            val useRoot = !envConfig.isDeveloperUserReady()
            val guestBashArgs = if (!useRoot && File(envConfig.ubuntuHomeHostDir, ".bashrc").exists()) {
                listOf("/bin/bash", "--rcfile", "${EnvironmentConfig.CONTAINER_DEV_HOME}/.bashrc", "-i")
            } else {
                listOf("/bin/bash", "-i")
            }
            val prootCmd = envConfig.buildProotCommand(
                guestCommand = guestBashArgs,
                workingDir = safeHostCwd,
                asRoot = useRoot
            )
            Triple(
                prootCmd.first(),
                prootCmd.drop(1).toTypedArray(),
                envConfig.buildHostProotEnvironmentArray()
            )
        } else {
            val shell = envConfig.resolveShellBinary()
            val bashRc = File(envConfig.homeDir, ".bashrc")
            val shellArgs = if (shell.endsWith("/bash") && bashRc.exists()) {
                arrayOf("--rcfile", bashRc.absolutePath, "-i")
            } else if (shell.endsWith("/bash")) {
                arrayOf("-l")
            } else {
                emptyArray()
            }
            Triple(shell, shellArgs, envConfig.buildEnvironmentArray())
        }

        val sessionClient = object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {
                attachedView?.onScreenUpdated()
                onSessionUpdated()
            }

            override fun onTitleChanged(changedSession: TerminalSession) {}

            override fun onSessionFinished(finishedSession: TerminalSession) {
                onSessionEnded()
            }

            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
                if (text.isNullOrEmpty()) return
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Terminal", text))
            }

            override fun onPasteTextFromClipboard(session: TerminalSession?) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = clipboard.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    val paste = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
                    session?.write(paste)
                }
            }

            override fun onBell(session: TerminalSession) {}

            override fun onColorsChanged(session: TerminalSession) {
                attachedView?.onScreenUpdated()
            }

            override fun onTerminalCursorStateChange(state: Boolean) {
                attachedView?.setTerminalCursorBlinkerState(state, true)
            }

            override fun getTerminalCursorStyle(): Int = 0

            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        }

        val session = TerminalSession(
            executable,
            safeHostCwd.absolutePath,
            args,
            envArray,
            2500,
            sessionClient
        )
        activeSession = session
        return session
    }

    fun attachToView(view: TerminalView, session: TerminalSession) {
        attachedView = view
        view.setTerminalViewClient(createViewClient(view))
        view.setTextSize(28)
        view.attachSession(session)
        view.keepScreenOn = true
    }

    fun sendCommand(command: String) {
        activeSession?.write("$command\n")
    }

    fun sendRaw(sequence: String) {
        activeSession?.write(sequence)
    }

    fun restartSession(workingDirectory: File, onSessionUpdated: () -> Unit, onSessionEnded: () -> Unit) {
        activeSession?.finishIfRunning()
        activeSession = null
        val newSession = getOrCreateSession(workingDirectory, onSessionUpdated, onSessionEnded)
        attachedView?.attachSession(newSession)
    }

    fun setCtrlArmed(armed: Boolean) {
        ctrlArmed = armed
    }

    fun setAltArmed(armed: Boolean) {
        altArmed = armed
    }

    fun dispose() {
        activeSession?.finishIfRunning()
        activeSession = null
        attachedView = null
    }

    private fun createViewClient(view: TerminalView): TerminalViewClient {
        var currentTextSize = 28
        return object : TerminalViewClient {
            override fun onScale(scale: Float): Float {
                val next = (currentTextSize * scale).toInt().coerceIn(18, 56)
                currentTextSize = next
                view.setTextSize(next)
                return 1f
            }

            override fun onSingleTapUp(e: MotionEvent) {
                view.requestFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            }

            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = true
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}

            override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false
            override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

            override fun onLongPress(event: MotionEvent): Boolean = false

            override fun readControlKey(): Boolean {
                val res = ctrlArmed
                ctrlArmed = false
                return res
            }

            override fun readAltKey(): Boolean {
                val res = altArmed
                altArmed = false
                return res
            }

            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false

            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false

            override fun onEmulatorSet() {
                view.setTerminalCursorBlinkerRate(500)
                view.setTerminalCursorBlinkerState(true, true)
            }

            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        }
    }
}
