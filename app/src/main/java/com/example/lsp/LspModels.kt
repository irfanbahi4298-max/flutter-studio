package com.example.lsp

enum class DiagnosticSeverity {
    ERROR,
    WARNING,
    INFO
}

data class LspDiagnostic(
    val filePath: String,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val severity: DiagnosticSeverity,
    val message: String,
    val code: String? = null
)

data class LspCompletionItem(
    val label: String,
    val detail: String,
    val insertText: String,
    val kind: Int
)

data class LspTextEdit(
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val newText: String
)
