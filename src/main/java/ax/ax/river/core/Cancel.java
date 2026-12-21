package ax.ax.river.core;

import java.util.concurrent.CancellationException;

/** Cooperative cancellation token shared between the UI thread and generation workers. */
public final class Cancel {
	private volatile boolean cancelled;

	public void cancel() {
		cancelled = true;
	}

	public boolean isCancelled() {
		return cancelled;
	}

	/** Throws if cancelled; call this inside long loops. */
	public void check() {
		if (cancelled) throw new CancellationException("river generation cancelled");
	}
}
