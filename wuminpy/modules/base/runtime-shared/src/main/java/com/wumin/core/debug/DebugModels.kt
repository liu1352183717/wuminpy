package com.wumin.core.debug

data class Variable(
    val name: String,
    val value: String,
    val type: String?,
    val variablesReference: Int,
)

data class StackFrame(
    val id: Int,
    val name: String,
    val sourcePath: String?,
    val line: Int,
)

data class Scope(
    val name: String,
    val variablesReference: Int,
)

data class ThreadInfo(
    val id: Int,
    val name: String,
)

data class SessionSnapshot(
    val taskId: String,
    val filePath: String,
    val state: String,
    val port: Int,
    val threadId: Int,
    val lastError: String?,
)
