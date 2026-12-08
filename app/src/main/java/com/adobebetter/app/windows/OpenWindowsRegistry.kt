package com.adobebetter.app.windows

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.ui.document.DocumentWindowActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

data class OpenDocumentWindow(
    val windowId: String,
    val documentKey: String,
    val uriString: String,
    val canonicalPath: String,
    val displayName: String,
    val type: DocumentType,
    val hasUnsavedChanges: Boolean = false,
    val currentPage: Int = 1,
    val totalPages: Int = 1,
    val lastFocusedAt: Long = System.currentTimeMillis()
)

object OpenWindowsRegistry {

    const val EXTRA_CANONICAL_PATH = "extra_canonical_path"
    const val EXTRA_URI_STRING = "extra_uri_string"
    const val EXTRA_DISPLAY_NAME = "extra_display_name"
    const val EXTRA_DOC_TYPE = "extra_doc_type"
    const val EXTRA_IS_SAF = "extra_is_saf"
    const val EXTRA_WINDOW_ID = "extra_window_id"

    private val _openWindows = MutableStateFlow<List<OpenDocumentWindow>>(emptyList())
    val openWindows: StateFlow<List<OpenDocumentWindow>> = _openWindows.asStateFlow()

    private val closeCallbacks = mutableMapOf<String, () -> Unit>()

    fun registerOrUpdate(window: OpenDocumentWindow, onCloseRequested: (() -> Unit)? = null) {
        if (onCloseRequested != null) {
            synchronized(closeCallbacks) {
                closeCallbacks[window.windowId] = onCloseRequested
            }
        }
        _openWindows.update { current ->
            val filtered = current.filterNot { it.windowId == window.windowId }
            (listOf(window) + filtered).sortedByDescending { it.lastFocusedAt }
        }
    }

    fun unregister(windowId: String) {
        synchronized(closeCallbacks) {
            closeCallbacks.remove(windowId)
        }
        _openWindows.update { current -> current.filterNot { it.windowId == windowId } }
    }

    fun requestCloseWindow(windowId: String) {
        val cb = synchronized(closeCallbacks) { closeCallbacks[windowId] }
        if (cb != null) {
            cb.invoke()
        } else {
            unregister(windowId)
        }
    }

    fun launchDocumentWindow(
        context: Context,
        item: DocumentFileItem,
        openInSeparateWindow: Boolean = true
    ) {
        val windowUri = if (item.canonicalPath.startsWith("/")) {
            Uri.fromFile(File(item.canonicalPath))
        } else {
            Uri.parse(item.uriString)
        }

        val intent = Intent(context, DocumentWindowActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = windowUri
            putExtra(EXTRA_CANONICAL_PATH, item.canonicalPath)
            putExtra(EXTRA_URI_STRING, item.uriString)
            putExtra(EXTRA_DISPLAY_NAME, item.displayName)
            putExtra(EXTRA_DOC_TYPE, item.type.name)
            putExtra(EXTRA_IS_SAF, item.isSafUri)
            putExtra(EXTRA_WINDOW_ID, item.stableKey)

            if (item.isSafUri) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }

            if (openInSeparateWindow) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }
        context.startActivity(intent)
    }

    fun focusExistingWindow(context: Context, window: OpenDocumentWindow) {
        val dataUri = if (window.canonicalPath.startsWith("/")) {
            Uri.fromFile(File(window.canonicalPath))
        } else {
            Uri.parse(window.uriString)
        }
        val intent = Intent(context, DocumentWindowActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = dataUri
            putExtra(EXTRA_CANONICAL_PATH, window.canonicalPath)
            putExtra(EXTRA_URI_STRING, window.uriString)
            putExtra(EXTRA_DISPLAY_NAME, window.displayName)
            putExtra(EXTRA_DOC_TYPE, window.type.name)
            putExtra(EXTRA_WINDOW_ID, window.windowId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        context.startActivity(intent)
    }
}
