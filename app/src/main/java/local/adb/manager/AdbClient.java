package local.adb.manager;

import android.content.Context;
import android.util.Base64;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.*;
import java.security.spec.*;
import javax.crypto.Cipher;

final class AdbClient {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, WRTE = 0x45545257, CLSE = 0x45534c43;
    private static final byte[] EMPTY = {};
    private static final byte[] SHA1_DIGEST_INFO = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05,
        0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    private final Context context;
    private final String host;
    private final int port;
    private final java.util.concurrent.atomic.AtomicReference<Runnable> firstReply =
            new java.util.concurrent.atomic.AtomicReference<>();
    void onConnected(Runnable action) { firstReply.set(action); }

    // A separate, foreground-only shell reports EOF immediately and bounds silent Wi-Fi loss.
    final class Watch implements Closeable {
        private volatile Socket active;
        private volatile boolean stopped;
        void listen(java.util.function.Consumer<String[]> identity) throws Exception {
            if (stopped) return;
            try (Channel channel = new Channel("shell:getprop ro.product.model; getprop ro.build.characteristics; getprop ro.serialno; getprop ro.product.manufacturer; settings get global device_name; getprop ro.build.version.release; while echo NEXO; do sleep 2; done", 5000, this)) {
                byte[] buffer = new byte[128];
                ByteArrayOutputStream header = new ByteArrayOutputStream();
                int count, lines = 0;
                while (!stopped && (count = channel.read(buffer, 0, buffer.length)) != -1) {
                    for (int i=0; i<count && lines<6; i++) {
                        header.write(buffer[i]);
                        if (header.size()>2048) throw new IOException("Identidad ADB inválida");
                        if (buffer[i]=='\n' && ++lines==6) {
                            String[] fields=header.toString("UTF-8").split("\n",-1);
                            for(int j=0;j<6;j++){
                                fields[j]=fields[j].trim();
                                if(fields[j].matches("(?i)null|unknown|0+|error:.*|security exception.*"))fields[j]="";
                            }
                            identity.accept(fields);
                        }
                    }
                }
            } finally { active = null; }
        }
        public void close() {
            stopped = true;
            Socket s = active;
            if (s != null) try { s.close(); } catch (IOException ignored) { }
        }
    }

    AdbClient(Context context, String host, int port) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.port = port;
    }

    String shell(String command, int timeout) throws Exception {
        try (Channel channel = new Channel("shell:" + command, timeout)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = channel.read(buffer, 0, buffer.length)) != -1) {
                if (output.size() + count > 2_000_000) throw new IOException("Respuesta demasiado grande");
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8").trim();
        }
    }

    void push(String path, InputStream source) throws Exception {
        push(path, source, null);
    }

    void push(String path, InputStream source, java.util.function.IntConsumer progress) throws Exception {
        try (Channel channel = new Channel("sync:", 30000)) {
            channel.syncPayload("SEND", ascii(path + ",33206"));
            byte[] buffer = new byte[65536];
            int count;
            while ((count = source.read(buffer)) != -1) {
                channel.syncHeader("DATA", count);
                channel.write(buffer, 0, count);
                if (progress != null) progress.accept(count);
            }
            channel.syncHeader("DONE", (int) (System.currentTimeMillis() / 1000));
            String reply = new String(channel.readBytes(4), StandardCharsets.US_ASCII);
            int length = channel.readInt();
            if (!reply.equals("OKAY")) throw new IOException(channel.syncError(reply, length));
        }
    }

    void pull(String path, OutputStream destination) throws Exception {
        try (Channel channel = new Channel("sync:", 30000)) {
            channel.syncPayload("RECV", ascii(path));
            while (true) {
                String reply = new String(channel.readBytes(4), StandardCharsets.US_ASCII);
                int length = channel.readInt();
                if (reply.equals("DONE")) return;
                if (!reply.equals("DATA")) throw new IOException(channel.syncError(reply, length));
                if (length <= 0 || length > 65536) throw new IOException("Bloque de archivo inválido");
                destination.write(channel.readBytes(length));
            }
        }
    }

    private final class Channel implements Closeable {
        private final Socket socket = new Socket();
        private final InputStream input;
        private final OutputStream output;
        private final int remote;
        private byte[] pending = EMPTY;
        private int position;
        private boolean closed;

        Channel(String service, int timeout) throws Exception {
            this(service, timeout, null);
        }

        Channel(String service, int timeout, Watch watch) throws Exception {
            try {
                if (watch != null) {
                    watch.active = socket;
                    if (watch.stopped) throw new InterruptedIOException();
                }
                KeyPair keys = keys(context);
                socket.connect(new InetSocketAddress(host, port), 3500);
                socket.setSoTimeout(5000);
                input = socket.getInputStream();
                output = socket.getOutputStream();
                send(output, CNXN, 0x01000000, 4096, ascii("host::\0"));
                Packet packet = receive(input);
                if (packet.command == AUTH && packet.arg0 == 1 && packet.data.length == 20) {
                    Cipher signer = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                    signer.init(Cipher.ENCRYPT_MODE, keys.getPrivate());
                    byte[] digestInfo = ByteBuffer.allocate(SHA1_DIGEST_INFO.length + 20)
                            .put(SHA1_DIGEST_INFO).put(packet.data).array();
                    send(output, AUTH, 2, 0, signer.doFinal(digestInfo));
                    packet = receive(input);
                    if (packet.command == AUTH && packet.arg0 == 1) {
                        if (watch != null) throw new IOException("Autorización ADB perdida.");
                        send(output, AUTH, 3, 0, publicKey((RSAPublicKey) keys.getPublic()));
                        socket.setSoTimeout(25000);
                        try { packet = receive(input); }
                        catch (SocketTimeoutException error) {
                            throw new IOException("Autoriza la clave ADB en el dispositivo de destino y vuelve a intentar.");
                        }
                    }
                }
                if (packet.command != CNXN) throw new IOException("ADB rechazó la conexión.");
                socket.setSoTimeout(timeout);
                send(output, OPEN, 1, 0, ascii(service + "\0"));
                packet = receive(input);
                if (packet.command != OKAY || packet.arg1 != 1) throw new IOException("El destino rechazó el servicio ADB.");
                remote = packet.arg0;
                if (watch == null) {
                    Runnable action = firstReply.getAndSet(null);
                    if (action != null) action.run();
                }
            } catch (Exception error) {
                socket.close();
                throw error;
            }
        }

        private Packet packet() throws IOException {
            Packet packet = receive(input);
            if (packet.arg0 != remote || packet.arg1 != 1) throw new IOException("Canal ADB inesperado.");
            if (packet.command == CLSE) {
                closed = true;
                send(output, CLSE, 1, remote, EMPTY);
            }
            return packet;
        }

        int read(byte[] buffer, int offset, int count) throws IOException {
            while (position == pending.length) {
                if (closed) return -1;
                Packet packet = packet();
                if (packet.command == CLSE) return -1;
                if (packet.command != WRTE) throw new IOException("Respuesta ADB inesperada.");
                send(output, OKAY, 1, remote, EMPTY);
                pending = packet.data;
                position = 0;
            }
            int transferred = Math.min(count, pending.length - position);
            System.arraycopy(pending, position, buffer, offset, transferred);
            position += transferred;
            return transferred;
        }

        byte[] readBytes(int count) throws IOException {
            byte[] bytes = new byte[count];
            int offset = 0;
            while (offset < count) {
                int read = read(bytes, offset, count - offset);
                if (read < 0) throw new EOFException("Transferencia ADB incompleta.");
                offset += read;
            }
            return bytes;
        }

        int readInt() throws IOException {
            return ByteBuffer.wrap(readBytes(4)).order(ByteOrder.LITTLE_ENDIAN).getInt();
        }

        void write(byte[] data, int offset, int length) throws IOException {
            while (length > 0) {
                int count = Math.min(length, 4096);
                byte[] frame = java.util.Arrays.copyOfRange(data, offset, offset + count);
                send(output, WRTE, 1, remote, frame);
                if (packet().command != OKAY) throw new IOException("Transferencia ADB rechazada.");
                offset += count;
                length -= count;
            }
        }

        void syncHeader(String command, int length) throws IOException {
            byte[] header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .put(ascii(command)).putInt(length).array();
            write(header, 0, header.length);
        }

        void syncPayload(String command, byte[] payload) throws IOException {
            syncHeader(command, payload.length);
            write(payload, 0, payload.length);
        }

        String syncError(String reply, int length) throws IOException {
            return reply.equals("FAIL") && length >= 0 && length <= 4096
                    ? new String(readBytes(length), StandardCharsets.UTF_8) : "Respuesta de transferencia inválida.";
        }

        @Override public void close() throws IOException {
            try {
                if (!closed) {
                    try { send(output, CLSE, 1, remote, EMPTY); }
                    catch (IOException ignored) { }
                }
            } finally {
                socket.close();
            }
        }
    }
    private static synchronized KeyPair keys(Context context) throws Exception {
        android.content.SharedPreferences store = context.getSharedPreferences("local_adb", Context.MODE_PRIVATE);
        String privateKey = store.getString("private", null);
        String publicKey = store.getString("public", null);
        if (privateKey != null && publicKey != null) {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            return new KeyPair(factory.generatePublic(new X509EncodedKeySpec(Base64.decode(publicKey, Base64.NO_WRAP))),
                    factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.decode(privateKey, Base64.NO_WRAP))));
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keys = generator.generateKeyPair();
        if (!store.edit().putString("private", b64(keys.getPrivate().getEncoded()))
                .putString("public", b64(keys.getPublic().getEncoded())).commit()) {
            throw new IOException("No se pudo guardar la identidad ADB");
        }
        return keys;
    }

    private static byte[] publicKey(RSAPublicKey key) {
        BigInteger modulus = key.getModulus();
        BigInteger word = BigInteger.ONE.shiftLeft(32);
        int inverse = modulus.modInverse(word).negate().intValue();
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(modulus);
        ByteBuffer payload = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        payload.putInt(64).putInt(inverse);
        for (int index = 0; index < 64; index++) payload.putInt(modulus.shiftRight(index * 32).intValue());
        for (int index = 0; index < 64; index++) payload.putInt(rr.shiftRight(index * 32).intValue());
        payload.putInt(key.getPublicExponent().intValue());
        return ascii(b64(payload.array()) + " Herramientas-ADB@Android\0");
    }

    private static String b64(byte[] data) { return Base64.encodeToString(data, Base64.NO_WRAP); }
    private static byte[] ascii(String value) { return value.getBytes(StandardCharsets.US_ASCII); }

    private static void send(OutputStream output, int command, int arg0, int arg1, byte[] data) throws IOException {
        int checksum = 0;
        for (byte value : data) checksum += value & 255;
        output.write(ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(command).putInt(arg0).putInt(arg1).putInt(data.length)
                .putInt(checksum).putInt(~command).array());
        output.write(data);
        output.flush();
    }

    private static Packet receive(InputStream input) throws IOException {
        DataInputStream stream = new DataInputStream(input);
        byte[] header = new byte[24];
        stream.readFully(header);
        ByteBuffer fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        int command = fields.getInt(), arg0 = fields.getInt(), arg1 = fields.getInt(), size = fields.getInt();
        fields.getInt();
        if (fields.getInt() != ~command || size < 0 || size > 65536) throw new IOException("Trama ADB inválida");
        byte[] data = new byte[size];
        stream.readFully(data);
        return new Packet(command, arg0, arg1, data);
    }

    private static final class Packet {
        final int command, arg0, arg1;
        final byte[] data;
        Packet(int command, int arg0, int arg1, byte[] data) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.data = data;
        }
    }
}


