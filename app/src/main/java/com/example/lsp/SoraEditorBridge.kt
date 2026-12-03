package com.example.lsp

import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.core.EditorThemeOption
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.runBlocking
import org.eclipse.tm4e.core.registry.IThemeSource
import java.io.File

object SoraEditorBridge {

    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appContext = context.applicationContext
            FileProviderRegistry.getInstance().addFileProvider(
                AssetsFileResolver(appContext.assets)
            )
            val themeRegistry = ThemeRegistry.getInstance()
            EditorThemeOption.entries.forEach { theme ->
                try {
                    appContext.assets.open(theme.assetPath).use { stream ->
                        val source = IThemeSource.fromInputStream(stream, theme.assetPath, null)
                        val model = ThemeModel(source, theme.id)
                        model.isDark = true
                        themeRegistry.loadTheme(model)
                    }
                } catch (_: Exception) {
                }
            }
            themeRegistry.setTheme(EditorThemeOption.VSCODE_DARK_PLUS.id)
            try {
                GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
            } catch (_: Exception) {
            }
            initialized = true
        }
    }

    fun applyTheme(editor: CodeEditor, theme: EditorThemeOption) {
        try {
            ThemeRegistry.getInstance().setTheme(theme.id)
            editor.colorScheme = TextMateColorScheme.create(ThemeRegistry.getInstance())
        } catch (_: Exception) {
        }
    }

    fun applyTypeface(context: Context, editor: CodeEditor) {
        val typeface = ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
        editor.typefaceText = typeface
        editor.typefaceLineNumber = typeface
    }

    fun applyLanguageForFile(
        editor: CodeEditor,
        filePath: String,
        lspClient: DartLspClient
    ) {
        val ext = filePath.substringAfterLast('.', "").lowercase()
        val scope = when (ext) {
            "dart" -> "source.dart"
            "yaml", "yml" -> "source.yaml"
            "json", "arb" -> "source.json"
            else -> null
        }
        if (scope == null) {
            editor.setEditorLanguage(null)
            return
        }
        try {
            val tmLang = TextMateLanguage.create(scope, true)
            if (ext == "dart") {
                editor.setEditorLanguage(
                    DartLspAwareLanguage(
                        delegate = tmLang,
                        file = File(filePath),
                        lspClient = lspClient
                    )
                )
            } else {
                editor.setEditorLanguage(tmLang)
            }
        } catch (_: Exception) {
        }
    }

    fun applyDiagnostics(editor: CodeEditor, diagnostics: List<LspDiagnostic>) {
        val content = editor.text
        val container = DiagnosticsContainer()
        val lineCount = content.lineCount.coerceAtLeast(1)

        diagnostics.forEach { diag ->
            val startLine = diag.startLine.coerceIn(0, lineCount - 1)
            val endLine = diag.endLine.coerceIn(startLine, lineCount - 1)
            val startMaxCol = content.getColumnCount(startLine)
            val endMaxCol = content.getColumnCount(endLine)
            val startCol = diag.startColumn.coerceIn(0, startMaxCol)
            val endCol = diag.endColumn.coerceIn(0, endMaxCol)

            val startIdx = content.getCharIndex(startLine, startCol)
            var endIdx = content.getCharIndex(endLine, endCol)
            if (endIdx <= startIdx) {
                endIdx = (startIdx + 1).coerceAtMost(content.length)
            }

            val severity: Short = when (diag.severity) {
                DiagnosticSeverity.ERROR -> DiagnosticRegion.SEVERITY_ERROR
                DiagnosticSeverity.WARNING -> DiagnosticRegion.SEVERITY_WARNING
                DiagnosticSeverity.INFO -> DiagnosticRegion.SEVERITY_TYPO
            }
            container.addDiagnostic(
                DiagnosticRegion(
                    startIdx,
                    endIdx,
                    severity,
                    0L,
                    DiagnosticDetail(diag.message)
                )
            )
        }
        editor.diagnostics = container
    }
}

private class DartLspAwareLanguage(
    private val delegate: Language,
    private val file: File,
    private val lspClient: DartLspClient
) : Language by delegate {

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle
    ) {
        val lineText = content.getLine(position.line).toString()
        val col = position.column.coerceAtMost(lineText.length)
        var start = col
        while (start > 0 && (lineText[start - 1].isLetterOrDigit() || lineText[start - 1] == '_')) {
            start--
        }
        val prefix = lineText.substring(start, col)
        val prefixLength = prefix.length

        // Query live Dart Language Server if connected
        val lspItems = if (lspClient.isConnected.value) {
            runBlocking {
                lspClient.requestCompletions(file, position.line, position.column)
            }
        } else {
            emptyList()
        }

        if (lspItems.isNotEmpty()) {
            lspItems.forEach { item ->
                if (prefix.isEmpty() || item.label.startsWith(prefix, ignoreCase = true)) {
                    publisher.addItem(
                        SimpleCompletionItem(
                            item.label,
                            item.detail.ifBlank { "Dart LSP" },
                            prefixLength,
                            item.insertText
                        )
                    )
                }
            }
        } else {
            // Flutter & Dart fallback completions when LSP is warming up
            FLUTTER_SNIPPETS.forEach { (label, desc, body) ->
                if (prefix.isEmpty() || label.startsWith(prefix, ignoreCase = true)) {
                    publisher.addItem(SimpleCompletionItem(label, desc, prefixLength, body))
                }
            }
        }

        delegate.requireAutoComplete(content, position, publisher, extraArguments)
    }

    companion object {
        private val FLUTTER_SNIPPETS = listOf(
            Triple(
                "StatelessWidget",
                "Flutter StatelessWidget template",
                "class MyWidget extends StatelessWidget {\n  const MyWidget({super.key});\n\n  @override\n  Widget build(BuildContext context) {\n    return const Placeholder();\n  }\n}"
            ),
            Triple(
                "StatefulWidget",
                "Flutter StatefulWidget template",
                "class MyWidget extends StatefulWidget {\n  const MyWidget({super.key});\n\n  @override\n  State<MyWidget> createState() => _MyWidgetState();\n}\n\nclass _MyWidgetState extends State<MyWidget> {\n  @override\n  Widget build(BuildContext context) {\n    return const Placeholder();\n  }\n}"
            ),
            Triple("Scaffold", "Material Scaffold widget", "Scaffold(\n  appBar: AppBar(title: const Text('')),\n  body: const Center(),\n)"),
            Triple("Column", "Vertical flex layout", "Column(\n  children: [\n    \n  ],\n)"),
            Triple("Row", "Horizontal flex layout", "Row(\n  children: [\n    \n  ],\n)"),
            Triple("setState", "Trigger widget rebuild", "setState(() {\n  \n});")
        )
    }
}
