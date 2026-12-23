package net.freakyville.loottracker;

import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/** Sends lines to the desktop app on a background thread so the game never stutters. */
final class Bridge {
    private static final ExecutorService SENDER = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable task) {
            Thread thread = new Thread(task, "fvloottracker-bridge");
            thread.setDaemon(true);
            return thread;
        }
    });
    private static Socket socket;
    private static PrintWriter writer;

    private Bridge() {}

    static void send(final String line) {
        SENDER.execute(new Runnable() {
            @Override
            public void run() {
                write(line);
            }
        });
    }

    private static void write(String line) {
        try {
            if (writer == null) {
                socket = new Socket();
                socket.connect(new InetSocketAddress("127.0.0.1", 28765), 150);
                socket.setTcpNoDelay(true);
                writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), Charset.forName("UTF-8")), true);
            }
            writer.println(line);
            if (writer.checkError()) close();
        } catch (Exception ignored) {
            close();
        }
    }

    private static void close() {
        try { if (writer != null) writer.close(); } catch (Exception ignored) {}
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        writer = null;
        socket = null;
    }

    static String escape(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        for (char c : value.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.toString();
    }
}
