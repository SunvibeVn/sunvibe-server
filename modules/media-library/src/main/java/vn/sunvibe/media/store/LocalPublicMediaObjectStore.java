package vn.sunvibe.media.store;

import com.github.f4b6a3.ulid.UlidCreator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * The public store of dev, test and lan (listing-publish E06-S14 spec 5.8): files under a root, and a small HTTP server on
 * the host and port of the base URL that stands in for the image domain. It answers GET and HEAD for the two addresses of a
 * copy and 404 for everything else; a request path is only ever matched against that form, never resolved. A put writes a
 * temporary file and links it to the key, as {@link LocalMediaObjectStore} does. The calls work on local files, so they do
 * not measure the time their caller gives.
 */
public class LocalPublicMediaObjectStore implements PublicMediaObjectStore, AutoCloseable {

    private static final String TEMP_PREFIX = ".tmp-";
    private static final int SERVER_THREADS = 4;
    private static final int DEFAULT_PORT = 80;
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;
    private static final int FAILED = 500;

    private final Path root;
    private final HttpServer server;
    private final ExecutorService threads;

    private LocalPublicMediaObjectStore(Path root, HttpServer server, ExecutorService threads) {
        this.root = root;
        this.server = server;
        this.threads = threads;
    }

    /**
     * Makes the folder when it is missing and starts the server.
     *
     * @throws IllegalStateException when the folder cannot be made or the address is taken
     */
    public static LocalPublicMediaObjectStore open(Path root, URI baseUrl) {
        Path folder = root.toAbsolutePath().normalize();
        HttpServer server;
        try {
            Files.createDirectories(folder);
            server = HttpServer.create(new InetSocketAddress(baseUrl.getHost(),
                    baseUrl.getPort() < 0 ? DEFAULT_PORT : baseUrl.getPort()), 0);
        } catch (IOException e) {
            throw new IllegalStateException("The local public store cannot make its folder or listen on its base URL", e);
        }
        ExecutorService threads = Executors.newFixedThreadPool(SERVER_THREADS, runnable -> {
            Thread thread = new Thread(runnable, "local-public-media");
            thread.setDaemon(true);
            return thread;
        });
        LocalPublicMediaObjectStore store = new LocalPublicMediaObjectStore(folder, server, threads);
        server.setExecutor(threads);
        server.createContext("/", store::serve);
        server.start();
        return store;
    }

    @Override
    public PutOutcome putCreateOnly(String key, byte[] content, Duration atMost) {
        PublicMediaObjectStore.requireWrittenKey(key);
        Path target = root.resolve(key);
        Path temp = target.resolveSibling(TEMP_PREFIX + UlidCreator.getMonotonicUlid());
        try {
            Files.createDirectories(target.getParent());
            Files.write(temp, content, StandardOpenOption.CREATE_NEW);
            // A hard link is made only when the key does not exist, in one step; a move would replace it on Linux (SV-068)
            Files.createLink(target, temp);
            return PutOutcome.CREATED;
        } catch (FileAlreadyExistsException e) {
            return PutOutcome.EXISTS;
        } catch (IOException e) {
            throw new StoreUnavailableException(StoreUnavailableException.SERVER_ERROR);
        } finally {
            deleteQuietly(temp);
        }
    }

    @Override
    public void delete(Collection<String> keys, Duration atMost) {
        PublicMediaObjectStore.requireOneDelete(keys);
        List<Path> files = keys.stream().map(this::inside).toList();
        try {
            for (Path file : files) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            throw new StoreUnavailableException(StoreUnavailableException.SERVER_ERROR);
        }
    }

    @Override
    public KeyPage list(String startAfterOrNull, int maxKeys, Duration atMost) {
        if (!Files.isDirectory(root)) {
            // The store itself is missing: that is no empty store
            throw new StoreUnavailableException(StoreUnavailableException.SERVER_ERROR);
        }
        List<String> keys;
        try (Stream<Path> files = Files.walk(root)) {
            keys = files.filter(Files::isRegularFile)
                    .filter(file -> !file.getFileName().toString().startsWith(TEMP_PREFIX))
                    .map(file -> root.relativize(file).toString().replace('\\', '/'))
                    .filter(key -> startAfterOrNull == null || key.compareTo(startAfterOrNull) > 0)
                    .sorted().toList();
        } catch (IOException | UncheckedIOException e) {
            throw new StoreUnavailableException(StoreUnavailableException.SERVER_ERROR);
        }
        return new KeyPage(keys.subList(0, Math.min(maxKeys, keys.size())), keys.size() > maxKeys);
    }

    /** Ends the server and its threads; the files stay. */
    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }

    /** Any key a listing can name, but none that leaves the root. */
    private Path inside(String key) {
        Path file = root.resolve(key).normalize();
        if (!file.startsWith(root) || file.equals(root)) {
            throw new IllegalArgumentException("Not a key of this store.");
        }
        return file;
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            boolean head = "HEAD".equals(exchange.getRequestMethod());
            String path = exchange.getRequestURI().getRawPath();
            if ((!head && !"GET".equals(exchange.getRequestMethod())) || path == null || !path.startsWith("/")
                    || !WRITTEN_KEY.matcher(path.substring(1)).matches()) {
                refuse(exchange, NOT_FOUND);
                return;
            }
            byte[] content;
            try {
                content = Files.readAllBytes(root.resolve(path.substring(1)));
            } catch (NoSuchFileException e) {
                refuse(exchange, NOT_FOUND);
                return;
            } catch (IOException e) {
                // Not 404: that would say the copy is gone
                refuse(exchange, FAILED);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", CONTENT_TYPE);
            exchange.getResponseHeaders().set("Cache-Control", CACHE_CONTROL);
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            if (head) {
                exchange.getResponseHeaders().set("Content-Length", Integer.toString(content.length));
                exchange.sendResponseHeaders(OK, -1);
                return;
            }
            exchange.sendResponseHeaders(OK, content.length == 0 ? -1 : content.length);
            exchange.getResponseBody().write(content);
        }
    }

    private static void refuse(HttpExchange exchange, int status) throws IOException {
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, -1);
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // A left-over temporary name is in no listing and is never served (dev, test and lan only)
        }
    }
}
