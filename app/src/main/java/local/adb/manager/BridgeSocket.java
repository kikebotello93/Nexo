package local.adb.manager;

import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;

final class BridgeSocket implements Closeable {
    static final String KEY="adbkike-bridge-v1";
    private static final SecureRandom random=new SecureRandom();
    private final Socket raw=new Socket();
    private InputStream in;
    private OutputStream out;
    private final String session=UUID.randomUUID().toString();
    private final String target;
    private JSONObject request;
    private final LanV1.Session stream;
    volatile boolean changed;
    JSONObject response;

    BridgeSocket(String id) {
        target=id;
        stream=new LanV1.Session(new LanV1.Device(id,"PC",LanV1.Platform.WINDOWS,false,
                LanV1.State.CONNECTING),session,msg -> request=msg);
    }

    static KeyStore keys() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }

    private static synchronized X509KeyManager identity(boolean pairing) throws Exception {
        KeyStore ks=keys();
        if (!ks.containsAlias(KEY)) {
            if (!pairing) throw new GeneralSecurityException("Missing key");
            KeyPairGenerator generator=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_SIGN)
                // Conscrypt also signs prehashed ECDSA handshake data with NONEwithECDSA.
                .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(new javax.security.auth.x500.X500Principal("CN=ADBkike Android"))
                .build());
            generator.generateKeyPair();
        }
        PrivateKey key=(PrivateKey)ks.getKey(KEY,null);
        X509Certificate cert=(X509Certificate)ks.getCertificate(KEY);
        return new X509KeyManager() {
            public String chooseClientAlias(String[] types,Principal[] issuers,Socket socket){return KEY;}
            public String[] getClientAliases(String type,Principal[] issuers){return new String[]{KEY};}
            public X509Certificate[] getCertificateChain(String alias){return new X509Certificate[]{cert};}
            public PrivateKey getPrivateKey(String alias){return key;}
            public String chooseServerAlias(String type,Principal[] issuers,Socket socket){return null;}
            public String[] getServerAliases(String type,Principal[] issuers){return null;}
        };
    }

    static String b64(byte[] data) { return Base64.encodeToString(data,Base64.NO_WRAP); }

    SSLSocket openTls(String ip,int port,boolean pairing) throws Exception {
        SSLContext context=SSLContext.getInstance("TLS");
        X509TrustManager pins=new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] chain,String auth) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain,String auth) throws CertificateException {
                try {
                    byte[] fp=MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    StringBuilder hex=new StringBuilder();
                    for(byte b:fp) hex.append(String.format(Locale.ROOT,"%02X",b));
                    changed=!target.equals(hex.toString());
                    if(changed) throw new CertificateException("Identity changed");
                    chain[0].checkValidity();
                } catch(NoSuchAlgorithmException e) { throw new CertificateException(e); }
            }
        };
        context.init(new KeyManager[]{identity(pairing)},new TrustManager[]{pins},random);
        raw.connect(new InetSocketAddress(ip,port),3500);
        raw.setTcpNoDelay(true);
        raw.setSoTimeout(6000);
        SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(raw,ip,port,true);
        tls.startHandshake();
        return tls;
    }
    void connect(String ip,int port,boolean pairing) throws Exception {
        SSLSocket tls=openTls(ip,port,pairing);
        in=tls.getInputStream();
        out=tls.getOutputStream();
        byte[] nonce=new byte[16];
        random.nextBytes(nonce);
        String key=b64(nonce);
        String header="GET /v1 HTTP/1.1\r\nHost: "+ip+":"+port+"\r\nUpgrade: websocket\r\n"+
            "Connection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "+key+"\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        StringBuilder response=new StringBuilder();
        while(!response.toString().endsWith("\r\n\r\n")) {
            if(response.length()>4096)throw new IOException();
            response.append((char)read());
        }
        String accept=b64(MessageDigest.getInstance("SHA-1").digest(
            (key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        if(!response.toString().startsWith("HTTP/1.1 101 ") ||
            !response.toString().contains("\r\nSec-WebSocket-Accept: "+accept+"\r\n"))throw new IOException();
    }

    private int read() throws IOException {
        int b=in.read();
        if(b<0)throw new EOFException();
        return b;
    }

    synchronized boolean exchange(String type,Object... fields) throws Exception {
        stream.send(type,fields);
        byte[] bytes=request.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>4096) throw new IOException();
        ByteArrayOutputStream frame=new ByteArrayOutputStream();
        frame.write(0x81);
        if(bytes.length<126) frame.write(128+bytes.length);
        else { frame.write(254); frame.write(bytes.length>>8); frame.write(bytes.length); }
        byte[] mask=new byte[4];
        random.nextBytes(mask);
        frame.write(mask);
        for(int i=0;i<bytes.length;i++) frame.write(bytes[i]^mask[i%4]);
        out.write(frame.toByteArray());
        out.flush();
        if(read()!=129)throw new IOException();
        int n=read();
        if(n>126) throw new IOException();
        if(n==126)n=read()*256+read();
        if(n>4096)throw new IOException();
        byte[] reply=new byte[n];
        new DataInputStream(in).readFully(reply);
        JSONObject msg=LanV1.parse(new String(reply,StandardCharsets.UTF_8));
        if(!target.equals(msg.getString("target")) || !session.equals(msg.getString("session")) ||
            !type.equals(msg.getString("type")) || request.getLong("seq")!=msg.getLong("seq"))
            throw new IOException();
        response=msg.getJSONObject("payload");
        request=null;
        return response.getBoolean("ok");
    }
    public void close(){ try { raw.close(); } catch(IOException ignored) {} }
}
