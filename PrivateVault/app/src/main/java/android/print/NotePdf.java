package android.print;

import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;

/** Writes what a print adapter would print straight into a file. It stands in this package because only it may make the two callbacks. */
public final class NotePdf {
    public interface Done { void done(String error); }

    public static void write(final PrintDocumentAdapter from, PrintAttributes how, final ParcelFileDescriptor to, final Done done) {
        from.onStart();
        from.onLayout(null, how, new CancellationSignal(), new PrintDocumentAdapter.LayoutResultCallback() {
            @Override public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                from.onWrite(new PageRange[]{PageRange.ALL_PAGES}, to, new CancellationSignal(), new PrintDocumentAdapter.WriteResultCallback() {
                    @Override public void onWriteFinished(PageRange[] pages) { from.onFinish(); done.done(null); }
                    @Override public void onWriteFailed(CharSequence error) { done.done("write: " + error); }
                    @Override public void onWriteCancelled() { done.done("cancelled"); }
                });
            }
            @Override public void onLayoutFailed(CharSequence error) { done.done("layout: " + error); }
            @Override public void onLayoutCancelled() { done.done("cancelled"); }
        }, null);
    }
}
