package android.print

import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Writes a [PrintDocumentAdapter] straight to a PDF file with no print dialog. It lives in the `android.print` package only because
 * the layout and write callbacks have package-private constructors; this is the standard way to print a WebView to a file.
 */
object JarvisPdfPrint {
    fun write(adapter: PrintDocumentAdapter, attributes: PrintAttributes, out: File, onDone: (Throwable?) -> Unit) {
        val cancel = CancellationSignal()
        adapter.onLayout(null, attributes, cancel, object : PrintDocumentAdapter.LayoutResultCallback() {
            override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) {
                val fd = try {
                    out.parentFile?.mkdirs()
                    ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
                } catch (e: Exception) { onDone(e); return }
                adapter.onWrite(arrayOf(PageRange.ALL_PAGES), fd, cancel, object : PrintDocumentAdapter.WriteResultCallback() {
                    override fun onWriteFinished(pages: Array<out PageRange>?) { runCatching { fd.close() }; adapter.onFinish(); onDone(null) }
                    override fun onWriteFailed(error: CharSequence?) { runCatching { fd.close() }; adapter.onFinish(); onDone(IllegalStateException(error?.toString() ?: "The PDF could not be written.")) }
                    override fun onWriteCancelled() { runCatching { fd.close() }; adapter.onFinish(); onDone(IllegalStateException("Printing was cancelled.")) }
                })
            }
            override fun onLayoutFailed(error: CharSequence?) { adapter.onFinish(); onDone(IllegalStateException(error?.toString() ?: "The page layout failed.")) }
            override fun onLayoutCancelled() { adapter.onFinish(); onDone(IllegalStateException("Layout was cancelled.")) }
        }, null)
    }
}
