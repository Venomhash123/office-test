package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Password encryption of Office files ([MS-OFFCRYPTO]): writes "agile" AES-256, reads agile and "standard". */
public final class OfficeCrypto {
    private OfficeCrypto() {
    }

    /** Thrown when the password does not open the file. */
    public static class WrongPassword extends IOException {
        public WrongPassword() {
            super("Wrong password");
        }
    }

    private static final byte[] B_INPUT = hex("fea7d2763b4b9e79"), B_VALUE = hex("d7aa0f6d3061344e"),
            B_KEY = hex("146e0be7abacd0d6"), B_MACKEY = hex("5fb2ad010cb9e1f6"), B_MACVALUE = hex("a0677f02b22c8433");
    private static final int SPIN = 100000;

    /** True when the file is a compound file that holds an encrypted package. */
    public static boolean isEncrypted(byte[] file) {
        if (file == null || file.length < 512 || !OleReader.isOle(file)) return false;
        try {
            return new OleReader(file).stream("EncryptedPackage") != null;
        } catch (IOException e) {
            return false;
        }
    }

    public static byte[] encrypt(byte[] plain, String password) throws IOException {
        try {
            SecureRandom rnd = new SecureRandom();
            byte[] keySalt = new byte[16], pwSalt = new byte[16], secret = new byte[32], verifier = new byte[16], macKey = new byte[64];
            rnd.nextBytes(keySalt);
            rnd.nextBytes(pwSalt);
            rnd.nextBytes(secret);
            rnd.nextBytes(verifier);
            rnd.nextBytes(macKey);
            MessageDigest sha = MessageDigest.getInstance("SHA-512");
            byte[] h = passwordHash(sha, pwSalt, password, SPIN);
            byte[] encInput = aes(true, derive(sha, h, B_INPUT, 32), pwSalt, verifier);
            byte[] encValue = aes(true, derive(sha, h, B_VALUE, 32), pwSalt, sha.digest(verifier));
            byte[] encKey = aes(true, derive(sha, h, B_KEY, 32), pwSalt, secret);

            ByteArrayOutputStream pk = new ByteArrayOutputStream(plain.length + 4200);
            for (int i = 0; i < 8; i++) pk.write((int) (((long) plain.length) >> (8 * i)) & 0xFF);
            // at least 4096 bytes of cipher text, so that the container does not need a mini stream
            int padded = Math.max(4096, (plain.length + 15) / 16 * 16);
            for (int off = 0, seg = 0; off < padded; off += 4096, seg++) {
                byte[] block = new byte[Math.min(4096, padded - off)];
                if (off < plain.length) System.arraycopy(plain, off, block, 0, Math.min(block.length, plain.length - off));
                pk.write(aes(true, secret, iv(sha, keySalt, le32(seg), 16), block));
            }
            byte[] pkg = pk.toByteArray();

            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(macKey, "HmacSHA512"));
            byte[] macValue = mac.doFinal(pkg);
            byte[] encMacKey = aes(true, secret, iv(sha, keySalt, B_MACKEY, 16), macKey);
            byte[] encMacValue = aes(true, secret, iv(sha, keySalt, B_MACVALUE, 16), macValue);

            String attrs = "saltSize=\"16\" blockSize=\"16\" keyBits=\"256\" hashSize=\"64\" cipherAlgorithm=\"AES\" "
                    + "cipherChaining=\"ChainingModeCBC\" hashAlgorithm=\"SHA512\"";
            StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                    + "<encryption xmlns=\"http://schemas.microsoft.com/office/2006/encryption\" "
                    + "xmlns:p=\"http://schemas.microsoft.com/office/2006/keyEncryptor/password\">");
            x.append("<keyData ").append(attrs).append(" saltValue=\"").append(Base64Util.encode(keySalt)).append("\"/>");
            x.append("<dataIntegrity encryptedHmacKey=\"").append(Base64Util.encode(encMacKey))
                    .append("\" encryptedHmacValue=\"").append(Base64Util.encode(encMacValue)).append("\"/>");
            x.append("<keyEncryptors><keyEncryptor uri=\"http://schemas.microsoft.com/office/2006/keyEncryptor/password\">");
            x.append("<p:encryptedKey spinCount=\"").append(SPIN).append("\" ").append(attrs)
                    .append(" saltValue=\"").append(Base64Util.encode(pwSalt))
                    .append("\" encryptedVerifierHashInput=\"").append(Base64Util.encode(encInput))
                    .append("\" encryptedVerifierHashValue=\"").append(Base64Util.encode(encValue))
                    .append("\" encryptedKeyValue=\"").append(Base64Util.encode(encKey)).append("\"/>");
            x.append("</keyEncryptor></keyEncryptors></encryption>");
            while (x.length() < 4096 - 8) x.append(' '); // trailing space is allowed in XML
            byte[] xml = x.toString().getBytes("UTF-8");
            byte[] info = new byte[8 + xml.length];
            info[0] = 4;
            info[2] = 4;
            info[4] = 0x40;
            System.arraycopy(xml, 0, info, 8, xml.length);

            ByteArrayOutputStream out = new ByteArrayOutputStream(pkg.length + 8192);
            OleWriter.writeStreams(new String[]{"EncryptionInfo", "EncryptedPackage"}, new byte[][]{info, pkg}, out);
            return out.toByteArray();
        } catch (GeneralSecurityException e) {
            throw new IOException("Encryption failed: " + e.getMessage());
        }
    }

    public static byte[] decrypt(byte[] file, String password) throws IOException {
        OleReader ole = new OleReader(file);
        byte[] info = ole.stream("EncryptionInfo"), pkg = ole.stream("EncryptedPackage");
        if (info == null || pkg == null || info.length < 8 || pkg.length < 8) throw new IOException("Not an encrypted Office file");
        long size = 0;
        for (int i = 0; i < 8; i++) size |= (long) (pkg[i] & 0xFF) << (8 * i);
        if (size < 0 || size > pkg.length - 8) throw new IOException("The encrypted file is damaged");
        try {
            int major = info[0], minor = info[2];
            if (major == 4 && minor == 4) return agile(info, pkg, (int) size, password);
            if (minor == 2 && (major == 2 || major == 3 || major == 4)) return standard(info, pkg, (int) size, password);
            throw new IOException("This kind of encryption is not supported");
        } catch (GeneralSecurityException e) {
            throw new IOException("Decryption failed: " + e.getMessage());
        } catch (RuntimeException e) {
            throw new IOException("The encrypted file is damaged");
        }
    }

    private static byte[] agile(byte[] info, byte[] pkg, int size, String password) throws IOException, GeneralSecurityException {
        String xml = new String(info, 8, info.length - 8, "UTF-8");
        String kd = element(xml, "keyData"), ek = element(xml, "encryptedKey");
        byte[] pwSalt = Base64Util.decode(attr(ek, "saltValue"));
        MessageDigest sha = MessageDigest.getInstance(javaHash(attr(ek, "hashAlgorithm")));
        int keyBytes = Integer.parseInt(attr(ek, "keyBits")) / 8;
        byte[] h = passwordHash(sha, pwSalt, password, Integer.parseInt(attr(ek, "spinCount")));
        byte[] verifier = aes(false, derive(sha, h, B_INPUT, keyBytes), pwSalt, Base64Util.decode(attr(ek, "encryptedVerifierHashInput")));
        byte[] expect = aes(false, derive(sha, h, B_VALUE, keyBytes), pwSalt, Base64Util.decode(attr(ek, "encryptedVerifierHashValue")));
        byte[] actual = sha.digest(Arrays.copyOf(verifier, Integer.parseInt(attr(ek, "saltSize"))));
        if (!Arrays.equals(actual, Arrays.copyOf(expect, actual.length))) throw new WrongPassword();
        byte[] secret = aes(false, derive(sha, h, B_KEY, keyBytes), pwSalt, Base64Util.decode(attr(ek, "encryptedKeyValue")));
        secret = Arrays.copyOf(secret, Integer.parseInt(attr(kd, "keyBits")) / 8);
        byte[] keySalt = Base64Util.decode(attr(kd, "saltValue"));
        MessageDigest data = MessageDigest.getInstance(javaHash(attr(kd, "hashAlgorithm")));
        ByteArrayOutputStream out = new ByteArrayOutputStream(size + 4096);
        for (int off = 8, seg = 0; off < pkg.length && out.size() < size; off += 4096, seg++) {
            int n = Math.min(4096, pkg.length - off) / 16 * 16;
            out.write(aes(false, secret, iv(data, keySalt, le32(seg), 16), Arrays.copyOfRange(pkg, off, off + n)));
        }
        return Arrays.copyOf(out.toByteArray(), size);
    }

    private static byte[] standard(byte[] info, byte[] pkg, int size, String password) throws IOException, GeneralSecurityException {
        int headerSize = rd32(info, 8);
        int keyBits = rd32(info, 12 + 16);
        int p = 12 + headerSize;
        byte[] salt = Arrays.copyOfRange(info, p + 4, p + 20);
        byte[] encVerifier = Arrays.copyOfRange(info, p + 20, p + 36);
        byte[] encHash = Arrays.copyOfRange(info, p + 40, p + 72);
        MessageDigest sha = MessageDigest.getInstance("SHA-1");
        sha.update(salt);
        byte[] h = sha.digest(password.getBytes("UTF-16LE"));
        for (int i = 0; i < 50000; i++) {
            sha.update(le32(i));
            h = sha.digest(h);
        }
        sha.update(h);
        h = sha.digest(le32(0));
        byte[] two = new byte[40];
        for (int k = 0; k < 2; k++) {
            byte[] buf = new byte[64];
            Arrays.fill(buf, (byte) (k == 0 ? 0x36 : 0x5C));
            for (int i = 0; i < h.length; i++) buf[i] ^= h[i];
            System.arraycopy(sha.digest(buf), 0, two, 20 * k, 20);
        }
        byte[] key = Arrays.copyOf(two, (keyBits == 0 ? 128 : keyBits) / 8);
        Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] verifier = c.doFinal(encVerifier);
        byte[] expect = c.doFinal(encHash);
        if (!Arrays.equals(sha.digest(verifier), Arrays.copyOf(expect, 20))) throw new WrongPassword();
        byte[] body = c.doFinal(pkg, 8, (pkg.length - 8) / 16 * 16);
        return Arrays.copyOf(body, size);
    }

    // ---- helpers ----

    private static String element(String xml, String name) throws IOException {
        Matcher m = Pattern.compile("<(?:\\w+:)?" + name + "\\b[^>]*>").matcher(xml);
        if (!m.find()) throw new IOException("The encrypted file is damaged");
        return m.group();
    }

    private static String attr(String element, String name) throws IOException {
        Matcher m = Pattern.compile("\\b" + name + "=\"([^\"]*)\"").matcher(element);
        if (!m.find()) throw new IOException("The encrypted file is damaged");
        return m.group(1);
    }

    private static String javaHash(String name) {
        return name.startsWith("SHA") && name.indexOf('-') < 0 ? "SHA-" + name.substring(3) : name;
    }

    private static byte[] passwordHash(MessageDigest sha, byte[] salt, String password, int spin) throws IOException {
        sha.reset();
        sha.update(salt);
        byte[] h = sha.digest(password.getBytes("UTF-16LE"));
        for (int i = 0; i < spin; i++) {
            sha.update(le32(i));
            h = sha.digest(h);
        }
        return h;
    }

    private static byte[] derive(MessageDigest sha, byte[] h, byte[] blockKey, int bytes) {
        sha.update(h);
        return fit(sha.digest(blockKey), bytes);
    }

    private static byte[] iv(MessageDigest sha, byte[] salt, byte[] blockKey, int bytes) {
        sha.update(salt);
        return fit(sha.digest(blockKey), bytes);
    }

    private static byte[] fit(byte[] d, int n) {
        byte[] r = Arrays.copyOf(d, n);
        for (int i = d.length; i < n; i++) r[i] = 0x36;
        return r;
    }

    private static byte[] aes(boolean encrypt, byte[] key, byte[] iv, byte[] data) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        c.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(fit(iv, 16)));
        return c.doFinal(data);
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >>> 24)};
    }

    private static int rd32(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24;
    }

    private static byte[] hex(String s) {
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return r;
    }
}
