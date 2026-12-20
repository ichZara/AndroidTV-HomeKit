package uk.org.fancy.AndroidTvHomeKit;

import android.util.Log;
import java.util.concurrent.CopyOnWriteArrayList;

public class PollThread extends Thread {
    private static final String TAG = "HomeKit:PollThread";
    private volatile boolean shouldStop;
    private final CopyOnWriteArrayList<PollInterface> pollList = new CopyOnWriteArrayList<>();

    public PollThread() {
        super();
        setDaemon(true);
    }

    public void run() {
        Log.i(TAG, "Starting poll thread");

        while (!shouldStop) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Log.e(TAG, "Interrupted", e);
            }
            if (shouldStop) break;

            for (PollInterface poll: pollList) {
                try {
                    poll.poll();
                } catch (Throwable e) {
                    Log.e(TAG, "Error polling " + poll.toString(), e);
                }
            }
        }

        Log.i(TAG, "Poll thread completed");
    }

    public void setShouldStop() {
        shouldStop = true;
    }

    public interface PollInterface {
        public void poll() throws Exception;
    }

    public void add(PollInterface poll) {
        pollList.addIfAbsent(poll);
    }

    public void remove(PollInterface poll) {
        pollList.remove(poll);
    }
}
