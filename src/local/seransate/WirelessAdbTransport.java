// SPDX-License-Identifier: Apache-2.0
// Adapted from Shizuku's AdbClient.kt, AdbMessage.kt, AdbProtocol.kt and AdbPairingClient.kt.
package local.seransate;

import org.conscrypt.Conscrypt;
import moe.shizuku.manager.adb.PairingContext;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.net.ssl.SSLSocket;

final class WirelessAdbTransport implements AutoCloseable {
    private static final String LOOPBACK = "127.0.0.1";
    private static final int CONNECT_TIMEOUT_MS = 2500;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int PEER_INFO_BYTES = 8192;
    private static final int ADB_VERSION = 0x01000000;
    private static final int ADB_MAX_DATA = 4096;
    private static final int ADB_HEADER_BYTES = 24;
    private static final int CNXN = 0x4e584e43;
    private static final int OPEN = 0x4e45504f;
    private static final int OKAY = 0x59414b4f;
    private static final int CLSE = 0x45534c43;
    private static final int WRTE = 0x45545257;
    private static final int STLS = 0x534c5453;
    private static final byte[] NO_DATA = new byte[0];

    private DataInputStream input;
    private DataOutputStream output;
    private SSLSocket secure;

    private WirelessAdbTransport(Socket socket) throws IOException {
        setStreams(socket);
    }

    static boolean pair(Socket socket, int port, char[] code, WirelessAdbIdentity identity)
            throws IOException, GeneralSecurityException {
        connectLoopback(socket, port);
        try (SSLSocket tls = attachTls(socket, port, identity)) {
            return exchangePairing(tls, code, identity);
        }
    }

    private static boolean exchangePairing(SSLSocket tls, char[] code, WirelessAdbIdentity identity)
            throws IOException {
        byte[] material = Conscrypt.exportKeyingMaterial(tls, "adb-label\0", null, 64);
        if (material == null || material.length != 64) {
            throw new IOException("Local pairing TLS exporter is unavailable");
        }
        byte[] password = new byte[code.length + material.length];
        for (int i = 0; i < code.length; i++) {
            password[i] = (byte) code[i];
        }
        System.arraycopy(material, 0, password, code.length, material.length);
        Arrays.fill(material, (byte) 0);
        Arrays.fill(code, '\0');
        PairingContext pairing;
        try {
            pairing = new PairingContext(password);
        } finally {
            Arrays.fill(password, (byte) 0);
        }
        try (PairingContext exchange = pairing) {
            DataOutputStream output = new DataOutputStream(tls.getOutputStream());
            DataInputStream input = new DataInputStream(tls.getInputStream());
            writePairingPacket(output, 0, exchange.message());
            if (!exchange.initializeCipher(readPairingPacket(input, 0))) {
                return false;
            }
            byte[] publicKey = identity.protocolPublicKey();
            byte[] peerInfo = new byte[PEER_INFO_BYTES];
            System.arraycopy(publicKey, 0, peerInfo, 1, publicKey.length);
            writePairingPacket(output, 1, exchange.encrypt(peerInfo));
            byte[] peer = exchange.decrypt(readPairingPacket(input, 1));
            return peer != null && peer.length == PEER_INFO_BYTES;
        }
    }

    static WirelessAdbTransport connect(Socket socket, int port, WirelessAdbIdentity identity)
            throws IOException, GeneralSecurityException {
        connectLoopback(socket, port);
        WirelessAdbTransport client = new WirelessAdbTransport(socket);
        client.write(CNXN, ADB_VERSION, ADB_MAX_DATA, ascii("host::features=shell_v2\0"));
        if (client.read().command != STLS) {
            throw new IOException("Local debugger did not offer TLS");
        }
        client.write(STLS, ADB_VERSION, 0, NO_DATA);
        try {
            client.secure = attachTls(socket, port, identity);
            client.setStreams(client.secure);
            if (client.read().command != CNXN) {
                throw new AuthorizationException();
            }
        } catch (javax.net.ssl.SSLHandshakeException | EOFException rejected) {
            client.close();
            throw new AuthorizationException();
        } catch (IOException rejected) {
            client.close();
            throw rejected;
        }
        return client;
    }

    @Override
    public void close() {
        if (secure != null) {
            try {
                secure.close();
            } catch (IOException ignored) {
                // The loopback socket may have already been closed on cancellation.
            }
        }
    }

    boolean launch(PrivacyLaunch request) throws IOException {
        final int localId = 1;
        write(OPEN, localId, 0, ascii("shell,v2,raw:" + request.command() + "\0"));
        Packet accepted = read();
        int remoteId = accepted.first;
        if (accepted.command != OKAY || accepted.second != localId || remoteId == 0) {
            return false;
        }
        ShellExit exit = new ShellExit();
        for (int count = 0; count < 256; count++) {
            Packet packet = read();
            if (packet.second != localId || packet.first != remoteId) {
                break;
            }
            if (packet.command == CLSE) {
                write(CLSE, localId, remoteId, NO_DATA);
                return exit.complete();
            }
            if (packet.command != WRTE) {
                break;
            }
            exit.consume(packet.payload);
            write(OKAY, localId, remoteId, NO_DATA);
        }
        throw new IOException("Invalid local debugger launch response");
    }

    private static void connectLoopback(Socket socket, int port) throws IOException {
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(READ_TIMEOUT_MS);
        socket.connect(new InetSocketAddress(LOOPBACK, port), CONNECT_TIMEOUT_MS);
    }

    private static SSLSocket attachTls(Socket socket, int port, WirelessAdbIdentity identity)
            throws IOException, GeneralSecurityException {
        SSLSocket tls = (SSLSocket) identity.context().getSocketFactory()
                .createSocket(socket, LOOPBACK, port, true);
        try {
            tls.setEnabledProtocols(new String[]{"TLSv1.3"});
            tls.setSoTimeout(READ_TIMEOUT_MS);
            tls.startHandshake();
            return tls;
        } catch (IOException failure) {
            try {
                tls.close();
            } catch (IOException ignored) {
                // Preserve the handshake failure.
            }
            throw failure;
        }
    }

    private static void writePairingPacket(DataOutputStream output, int type, byte[] payload)
            throws IOException {
        if (payload == null || payload.length == 0) {
            throw new IOException("Invalid local pairing payload");
        }
        output.writeByte(1);
        output.writeByte(type);
        output.writeInt(payload.length);
        output.write(payload);
        output.flush();
    }

    private static byte[] readPairingPacket(DataInputStream input, int type) throws IOException {
        int version = input.readUnsignedByte();
        int packetType = input.readUnsignedByte();
        int length = input.readInt();
        if (version != 1 || packetType != type || length <= 0 || length > PEER_INFO_BYTES * 2) {
            throw new IOException("Invalid local pairing response");
        }
        byte[] payload = new byte[length];
        input.readFully(payload);
        return payload;
    }

    private void setStreams(Socket socket) throws IOException {
        input = new DataInputStream(socket.getInputStream());
        output = new DataOutputStream(socket.getOutputStream());
    }

    private void write(int command, int first, int second, byte[] payload) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(ADB_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(command).putInt(first).putInt(second).putInt(payload.length)
                .putInt(checksum(payload)).putInt(~command);
        output.write(header.array());
        output.write(payload);
        output.flush();
    }

    private Packet read() throws IOException {
        byte[] bytes = new byte[ADB_HEADER_BYTES];
        input.readFully(bytes);
        ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int command = header.getInt();
        int first = header.getInt();
        int second = header.getInt();
        int length = header.getInt();
        int checksum = header.getInt();
        if (header.getInt() != ~command || length < 0 || length > ADB_MAX_DATA) {
            throw new IOException("Invalid local debugger frame");
        }
        byte[] payload = new byte[length];
        input.readFully(payload);
        if (checksum(payload) != checksum) {
            throw new IOException("Invalid local debugger frame checksum");
        }
        return new Packet(command, first, second, payload);
    }

    private static int checksum(byte[] payload) {
        int total = 0;
        for (byte value : payload) {
            total += value & 0xff;
        }
        return total;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    static final class AuthorizationException extends IOException { }

    private static final class Packet {
        final int command;
        final int first;
        final int second;
        final byte[] payload;

        Packet(int command, int first, int second, byte[] payload) {
            this.command = command;
            this.first = first;
            this.second = second;
            this.payload = payload;
        }
    }

    // Shell v2 headers and data can span several ADB WRTE frames. Only read exit status.
    private static final class ShellExit {
        private final ByteBuffer header = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN);
        private int remaining;
        private int id;
        private int status = -1;

        boolean complete() {
            return status == 0 && remaining == 0 && header.position() == 0;
        }

        void consume(byte[] data) throws IOException {
            ByteBuffer chunk = ByteBuffer.wrap(data);
            while (chunk.hasRemaining()) {
                if (remaining > 0) {
                    int length = Math.min(chunk.remaining(), remaining);
                    if (id == 3) {
                        status = chunk.get() & 0xff;
                    } else {
                        chunk.position(chunk.position() + length);
                    }
                    remaining -= length;
                } else {
                    int length = Math.min(chunk.remaining(), header.remaining());
                    header.put(data, chunk.position(), length);
                    chunk.position(chunk.position() + length);
                    if (!header.hasRemaining()) {
                        header.flip();
                        id = header.get() & 0xff;
                        remaining = header.getInt();
                        header.clear();
                        if (remaining < 0 || remaining > 1024 * 1024 || (id == 3 && remaining != 1)) {
                            throw new IOException("Invalid local launch exit packet");
                        }
                    }
                }
            }
        }
    }
}
