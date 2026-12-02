package org.golfcoder.coderunner

import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.Serializable
import org.golfcoder.database.pgpayloads.Solution
import org.golfcoder.httpClient
import org.golfcoder.utils.bodyOrPrintException
import kotlin.math.absoluteValue
import kotlin.random.Random

class KotlinPlaygroundCoderunner : Coderunner(stdinCharLimit = 1_000_000) {

    @Serializable
    private class KotlinPlaygroundRunRequest(
        val args: String,
        val files: List<File>,
        val confType: String,
    ) {
        @Serializable
        class File(
            val name: String,
            val text: String,
            val publicId: String,
        )
    }

    @Serializable
    private class KotlinPlaygroundRunResponse(
        val exception: KotlinPlaygroundException?, // Runtime exception
        val text: String,
        val errors: Map<String, List<Error>>, // Filename to list of compile time errors
    ) {
        @Serializable
        class KotlinPlaygroundException(
            val message: String?,
            val fullName: String,
            val stackTrace: List<KotlinPlaygroundStacktraceElement>,
        ) {
            @Serializable
            class KotlinPlaygroundStacktraceElement(
                val methodName: String,
                val lineNumber: Int,
            )
        }

        @Serializable
        class Error(
            val interval: Interval,
            val message: String,
            val severity: String,
            val className: String,
        ) {
            @Serializable
            class Interval(
                val start: Position,
                val end: Position,
            ) {
                @Serializable
                class Position(
                    val line: Int,
                    val ch: Int,
                )
            }
        }
    }


    override suspend fun run(code: String, language: Solution.Language, stdin: String): Coderunner.RunResult {
        require(language == Solution.Language.KOTLIN)
        val stdInAsListString = stdin.split("\n").joinToString(",") { "\"\"\"$it\"\"\"" }
        val randomVariableName = "golfcoderStdInValue${Random.nextInt().absoluteValue}"

        val response = httpClient.post("https://api.kotlinlang.org/api/2.4.21/compiler/run") {
            contentType(ContentType.Application.Json)
            setBody(
                KotlinPlaygroundRunRequest(
                    args = "",
                    files = listOf(
                        KotlinPlaygroundRunRequest.File(
                            name = "File.kt",
                            // Inject stdin into readLine() function, as Kotlin Playground doesn't have a stdin.
                            // See https://youtrack.jetbrains.com/issue/KT-46705/Kotlin-Playground-Add-support-for-program-input
                            text = """$code
                                      val $randomVariableName = mutableListOf($stdInAsListString)
                                      fun readLine(): String? = $randomVariableName.removeFirstOrNull()
                                      fun readln(): String = $randomVariableName.removeFirstOrNull() ?: throw Exception("EOF has already been reached")
                                      fun readlnOrNull(): String? = $randomVariableName.removeFirstOrNull()
                                      """,
                            publicId = "",
                        )
                    ),
                    confType = "java",
                )
            )
        }.bodyOrPrintException<KotlinPlaygroundRunResponse>()

        mutableListOf("").removeAt(0)

        val playgroundErrorString = response.exception?.let { exception ->
            exception.fullName +
                    (exception.message?.let { ": $it" } ?: "") +
                    "\n" +
                    exception.stackTrace.filter { it.lineNumber > 0 }
                        .joinToString("\n") { "    ${it.methodName} at line ${it.lineNumber}" }
        }
            ?: response.errors.values.flatten().takeIf { it.isNotEmpty() }?.joinToString("\n") { error ->
                "${error.message} at line ${error.interval.start.line + 1}:${error.interval.start.ch + 1}"
            }

        // Kotlin playground only supports "rather short" execution time (<1s or so)
        if (response.text.contains("Evaluation stopped while it's taking too long")) {
            return RunResult(
                stdout = "",
                error = "Evaluation stopped while it's taking too long",
            )
        }

        val resultString = response.text
            .substringAfter("<outStream>", missingDelimiterValue = "")
            .substringBeforeLast("</outStream>", missingDelimiterValue = "")

        return RunResult(
            stdout = resultString,
            error = playgroundErrorString,
        )
    }
}