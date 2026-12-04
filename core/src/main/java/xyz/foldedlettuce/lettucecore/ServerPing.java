package xyz.foldedlettuce.lettucecore;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The vanilla server list ping, for "is it up and how many are on". Blocking, so never call it on the main thread. */
final class ServerPing {
    record Result(int online, int max) {}

    private static final Pattern PLAYERS = Pattern.compile("\"players\"\\s*:\\s*\\{");
    private static final Pattern ONLINE = Pattern.compile("\"online\"\\s*:\\s*(\\d+)");
    private static final Pattern MAX = Pattern.compile("\"max\"\\s*:\\s*(\\d+)");

    private ServerPing() {}

    /** Null if the server didn't answer. */
    static Result ping(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 1500);
            socket.setSoTimeout(1500);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());

            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream hello = new DataOutputStream(bytes);
            hello.writeByte(0); // handshake
            writeVarInt(hello, -1); // any protocol version
            byte[] name = host.getBytes(StandardCharsets.UTF_8);
            writeVarInt(hello, name.length);
            hello.write(name);
            hello.writeShort(port);
            writeVarInt(hello, 1); // next: status
            writeVarInt(out, bytes.size());
            out.write(bytes.toByteArray());
            out.write(new byte[]{1, 0}); // status request
            out.flush();

            readVarInt(in); // packet length
            if (readVarInt(in) != 0) return null;
            int length = readVarInt(in);
            if (length <= 0 || length > 1 << 20) return null;
            byte[] json = new byte[length];
            in.readFully(json);
            return parse(new String(json, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    static Result parse(String json) {
        Matcher players = PLAYERS.matcher(json);
        if (!players.find()) return new Result(0, 0);
        return new Result(number(ONLINE, json, players.end()), number(MAX, json, players.end()));
    }

    private static int number(Pattern pattern, String json, int from) {
        Matcher m = pattern.matcher(json);
        return m.find(from) ? Integer.parseInt(m.group(1)) : 0;
    }

    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            byte b = in.readByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return value;
        }
        throw new IOException("bad varint");
    }
}
