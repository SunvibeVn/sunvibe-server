package vn.sunvibe;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * One HTTP/1.1 request written byte by byte, for a header value {@code java.net.http.HttpClient} would change before it
 * sends it. Every character of a header line goes out as one byte, as the server reads it.
 */
public final class RawHttp {

	private static final int TIMEOUT_MILLIS = 30_000;

	private RawHttp() {
	}

	/** The status, the header lines and the body of one answer. */
	public record Answer(int status, List<String> headerLines, String body) {

		/** The value of the first header of that name, or null. */
		public String header(String name) {
			String prefix = name.toLowerCase(Locale.ROOT) + ":";
			return headerLines.stream().filter(line -> line.toLowerCase(Locale.ROOT).startsWith(prefix))
					.map(line -> line.substring(prefix.length()).trim()).findFirst().orElse(null);
		}
	}

	/** The characters a server reads when a client sends {@code text} in UTF-8: one per byte. */
	public static String utf8Bytes(String text) {
		return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
	}

	/** Sends the request on a connection of its own; {@code headerLines} are complete lines, {@code body} may be null. */
	public static Answer send(int port, String method, String path, List<String> headerLines, String body)
			throws IOException {
		byte[] content = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
		StringBuilder head = new StringBuilder(method + " " + path + " HTTP/1.1\r\nHost: localhost:" + port
				+ "\r\nConnection: close\r\n");
		headerLines.forEach(line -> head.append(line).append("\r\n"));
		if (body != null || !method.equals("GET")) {
			head.append("Content-Length: ").append(content.length).append("\r\n");
		}
		head.append("\r\n");
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout(TIMEOUT_MILLIS);
			socket.getOutputStream().write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
			socket.getOutputStream().write(content);
			socket.getOutputStream().flush();
			String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
			int end = answer.indexOf("\r\n\r\n");
			List<String> lines = List.of(answer.substring(0, end).split("\r\n"));
			boolean chunked = lines.stream().anyMatch(line -> line.equalsIgnoreCase("Transfer-Encoding: chunked"));
			String received = answer.substring(end + 4);
			return new Answer(Integer.parseInt(lines.get(0).split(" ")[1]), lines.subList(1, lines.size()),
					new String((chunked ? withoutChunks(received) : received).getBytes(StandardCharsets.ISO_8859_1),
							StandardCharsets.UTF_8));
		}
	}

	/** The body of a chunked answer, one character per byte: each chunk is its length in hex, a line end and the bytes. */
	private static String withoutChunks(String chunks) {
		StringBuilder body = new StringBuilder();
		int at = 0;
		while (true) {
			int lineEnd = chunks.indexOf("\r\n", at);
			int length = Integer.parseInt(chunks.substring(at, lineEnd), 16);
			if (length == 0) {
				return body.toString();
			}
			body.append(chunks, lineEnd + 2, lineEnd + 2 + length);
			at = lineEnd + 2 + length + 2;
		}
	}
}
