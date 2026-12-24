package com.example.browser

import android.content.Context
import android.net.Uri
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import java.util.concurrent.atomic.AtomicBoolean

data class FlattenedChoiceItem(
    val choice: PromptDelegate.ChoicePrompt.Choice,
    val isGroupHeader: Boolean,
    val indentLevel: Int
)

sealed class WebPromptRequest {
    abstract val title: String
    protected abstract val result: GeckoResult<PromptDelegate.PromptResponse>
    private val completed = AtomicBoolean(false)

    protected fun completeOnce(response: PromptDelegate.PromptResponse) {
        if (completed.compareAndSet(false, true)) {
            result.complete(response)
        }
    }

    abstract fun dismiss()

    class Choice(
        val prompt: PromptDelegate.ChoicePrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank {
            prompt.message.orEmpty().ifBlank { "Seleccionar opción" }
        }

        val isMultiple: Boolean
            get() = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE

        val flattenedItems: List<FlattenedChoiceItem> by lazy {
            buildList {
                fun appendChoices(
                    choices: Array<PromptDelegate.ChoicePrompt.Choice>?,
                    indent: Int
                ) {
                    if (choices == null) return
                    for (item in choices) {
                        if (item.separator) continue
                        val subItems = item.items
                        if (!subItems.isNullOrEmpty()) {
                            if (!item.label.isNullOrBlank()) {
                                add(FlattenedChoiceItem(item, isGroupHeader = true, indentLevel = indent))
                            }
                            appendChoices(subItems, indent + 1)
                        } else {
                            add(FlattenedChoiceItem(item, isGroupHeader = false, indentLevel = indent))
                        }
                    }
                }
                appendChoices(prompt.choices, 0)
            }
        }

        fun confirmSingle(choice: PromptDelegate.ChoicePrompt.Choice) {
            completeOnce(prompt.confirm(choice))
        }

        fun confirmMultiple(selected: List<PromptDelegate.ChoicePrompt.Choice>) {
            completeOnce(prompt.confirm(selected.toTypedArray()))
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    class Alert(
        val prompt: PromptDelegate.AlertPrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank { "Aviso de la página" }
        val message: String = prompt.message.orEmpty()

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    class Confirm(
        val prompt: PromptDelegate.ButtonPrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank { "Confirmar acción" }
        val message: String = prompt.message.orEmpty()

        fun confirmPositive() {
            completeOnce(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE))
        }

        fun confirmNegative() {
            completeOnce(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE))
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    class TextInput(
        val prompt: PromptDelegate.TextPrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank { "Entrada de texto" }
        val message: String = prompt.message.orEmpty()
        val defaultValue: String = prompt.defaultValue.orEmpty()

        fun confirmText(value: String) {
            completeOnce(prompt.confirm(value))
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    class DateTime(
        val prompt: PromptDelegate.DateTimePrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank {
            when (prompt.type) {
                PromptDelegate.DateTimePrompt.Type.TIME -> "Seleccionar hora"
                PromptDelegate.DateTimePrompt.Type.MONTH -> "Seleccionar mes"
                PromptDelegate.DateTimePrompt.Type.WEEK -> "Seleccionar semana"
                PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> "Fecha y hora"
                else -> "Seleccionar fecha"
            }
        }

        val formatHint: String = when (prompt.type) {
            PromptDelegate.DateTimePrompt.Type.TIME -> "HH:MM"
            PromptDelegate.DateTimePrompt.Type.MONTH -> "AAAA-MM"
            PromptDelegate.DateTimePrompt.Type.WEEK -> "AAAA-W##"
            PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> "AAAA-MM-DDTHH:MM"
            else -> "AAAA-MM-DD"
        }

        val defaultValue: String = prompt.defaultValue.orEmpty()

        fun confirmDateTime(value: String) {
            completeOnce(prompt.confirm(value))
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    class Color(
        val prompt: PromptDelegate.ColorPrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank { "Seleccionar color" }
        val defaultValue: String = prompt.defaultValue.orEmpty().ifBlank { "#8AB4F8" }

        fun confirmColor(hex: String) {
            completeOnce(prompt.confirm(hex))
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    class FilePicker(
        val prompt: PromptDelegate.FilePrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = prompt.title.orEmpty().ifBlank { "Seleccionar archivo" }
        val isMultiple: Boolean = prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE
        val mimeTypes: Array<String> = prompt.mimeTypes?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*")

        fun confirmUris(context: Context, uris: List<Uri>) {
            if (uris.isEmpty()) {
                dismiss()
            } else if (isMultiple) {
                completeOnce(prompt.confirm(context, uris.toTypedArray()))
            } else {
                completeOnce(prompt.confirm(context, uris.first()))
            }
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }

    /**
     * Basic Auth de un sitio (HTTP 401), no del proxy: las credenciales
     * del proxy tienen su propio flujo en GeckoEngineManager y nunca
     * llegan aquí. La contraseña solo vive en memoria para completar
     * esta petición; no se guarda en disco ni se reutiliza en otro
     * origen. Cancelar no autentica y no genera bucle: el sitio recibe
     * el rechazo y decide qué mostrar.
     */
    class Auth(
        val prompt: PromptDelegate.AuthPrompt,
        override val result: GeckoResult<PromptDelegate.PromptResponse>
    ) : WebPromptRequest() {
        override val title: String = "Iniciar sesión"

        /** URI que pide autenticación, tal como la reporta Gecko. */
        val uri: String = prompt.authOptions.uri.orEmpty()

        /** Host al que se enviarían las credenciales, para mostrarlo. */
        val host: String = SitePermissionRules.hostOf(uri)
            ?: uri.ifBlank { "este sitio" }

        val message: String = prompt.message.orEmpty()

        /** El sitio solo pide contraseña (usuario ya conocido). */
        val onlyPassword: Boolean = (prompt.authOptions.flags and
            PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0

        /** Hubo un intento anterior fallido en esta navegación. */
        val previousFailed: Boolean = (prompt.authOptions.flags and
            PromptDelegate.AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED) != 0

        val defaultUsername: String = prompt.authOptions.username.orEmpty()

        fun confirmCredentials(username: String, password: String) {
            if (onlyPassword) {
                completeOnce(prompt.confirm(password))
            } else {
                completeOnce(prompt.confirm(username, password))
            }
        }

        override fun dismiss() {
            completeOnce(prompt.dismiss())
        }
    }
}
