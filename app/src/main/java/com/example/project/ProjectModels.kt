package com.example.project

import java.io.File

enum class FlutterTemplate(val cliValue: String, val label: String, val subtitle: String) {
    APP("app", "Flutter Application", "Full Android/iOS mobile app with Material UI"),
    PACKAGE("package", "Dart Package", "Reusable pure-Dart library package"),
    PLUGIN("plugin", "Flutter Plugin", "Platform-channel plugin for Android & iOS")
}

data class RecentProject(
    val name: String,
    val path: String,
    val lastOpenedMillis: Long,
    val packageName: String = ""
)

data class FileNode(
    val name: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val depth: Int,
    val extension: String = name.substringAfterLast('.', "").lowercase(),
    val isExpanded: Boolean = false
)

data class OpenEditorTab(
    val filePath: String,
    val fileName: String,
    val content: String,
    val isDirty: Boolean = false
) {
    val extension: String get() = fileName.substringAfterLast('.', "").lowercase()
}

data class PubPackage(
    val name: String,
    val version: String,
    val description: String,
    val likes: Int? = null,
    val pubPoints: Int? = null
)

data class ApkBuildResult(
    val success: Boolean,
    val outputApk: File? = null,
    val message: String
)
