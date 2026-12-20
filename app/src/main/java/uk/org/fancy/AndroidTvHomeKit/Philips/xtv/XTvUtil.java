package uk.org.fancy.AndroidTvHomeKit.Philips.xtv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import android.util.Base64;
import android.util.Log;

public class XTvUtil {
    private final static String TAG = "HomeKit:XTvUtil";
    final static String digestAuthRealm = "XTV";
    final static String digestAuthNonceKey = "mySecretServerKey";
    final static String encryptionKey = "ZmVay1EQVFOaZhwQ4Kv81ypLAZNczV9sG4KkseXWn1NEk6cXmPKO/MCa9sryslvLCFMnNe4Z4CPXzToowvhHvA==";

    public static String generatePairSignature(int timestamp, String pin, boolean legacy) {
        try {
            byte[] secretKey = Base64.decode(encryptionKey, Base64.DEFAULT);
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secretKey, "HmacSHA1"));
            byte[] signature = mac.doFinal((timestamp + pin).getBytes(StandardCharsets.UTF_8));
            if (legacy) {
                char[] hex = "0123456789abcdef".toCharArray();
                byte[] encoded = new byte[signature.length * 2];
                for (int i = 0; i < signature.length; i++) {
                    encoded[i * 2] = (byte) hex[(signature[i] & 0xff) >>> 4];
                    encoded[i * 2 + 1] = (byte) hex[signature[i] & 0x0f];
                }
                signature = encoded;
            }
            return Base64.encodeToString(signature, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new RuntimeException("Error generating pair signature", e);
        }
    }

    public static String decrypt(String data) {
        if (data == null) return null;
        if (data.endsWith("\n")) data = data.substring(0, data.length() - 1);

        try {
            SecretKeySpec secretKeySpec = new SecretKeySpec(Base64.decode(encryptionKey, Base64.DEFAULT), 0, 16, "AES");

            byte[] decoded = Base64.decode(data, Base64.DEFAULT);
            byte[] iv = new byte[16];
            System.arraycopy(decoded, 0, iv, 0, 16);
            IvParameterSpec ivSpec = new IvParameterSpec(iv);

            byte[] encrypted = new byte[(decoded.length - 16)];
            System.arraycopy(decoded, 16, encrypted, 0, decoded.length - 16);

            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding");
            cipher.init(2, secretKeySpec, ivSpec);
            return new String(cipher.doFinal(encrypted), "UTF-8");
        } catch (Exception e) {
            Log.e(TAG, "Error decrypting " + data + ": " + e.toString());
            return null;
        }
    }

    public static String encrypt(String data) {
        try {
            SecretKeySpec secretKeySpec = new SecretKeySpec(Base64.decode(encryptionKey, Base64.DEFAULT), 0, 16, "AES");

            byte[] iv = new byte[16];
            (new SecureRandom()).nextBytes(iv);
            IvParameterSpec ipSpec = new IvParameterSpec(iv);

            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding");
            cipher.init(1, secretKeySpec, ipSpec);
            byte[] encrypted = cipher.doFinal(data.getBytes("UTF-8"));

            byte[] result = new byte[(iv.length + encrypted.length)];
            System.arraycopy(iv, 0, result, 0, iv.length);
            System.arraycopy(encrypted, 0, result, iv.length, encrypted.length);
            return Base64.encodeToString(result, Base64.DEFAULT);
        } catch (Exception e) {
            Log.e(TAG, "Error encrypting " + data + ": " + e.toString());
            return null;
        }
    }

    public static String generateServerNonce() {
        long timestamp = System.currentTimeMillis();
        String hash1 = hash(timestamp + ":" + digestAuthNonceKey);
        return Base64.encodeToString((timestamp + ":" + hash1).getBytes(), Base64.DEFAULT | Base64.NO_WRAP);
    }

    public static String generateDigestResponse(String username, String password, String method, String url, String nonce) {
        String ha1 = hash(username + ":" + digestAuthRealm + ":" + password);
        String ha2 = hash(method + ":" + url);

        return hash(ha1 + ":" + nonce + ":" + ha2);
    }

    public static String generateAuthorizationHeader(String username, String password, String method, String url) {
        String nonce = generateServerNonce();

        String response = generateDigestResponse(username, password, method, url, nonce);

        return "Digest username=\"" + username + "\", realm=\"" + digestAuthRealm + "\", " +
            "nonce=\"" + nonce + "\", uri=\"" + url + "\", response=\"" + response + "\", " +
            "algorithm=MD5";
    }

    private static String hash(String originalString) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] hash = digest.digest(originalString.getBytes());

            StringBuffer hexString = new StringBuffer();
            for (int i = 0; i < hash.length; i++) {
                String hex = Integer.toHexString(0xff & hash[i]);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException err) {
            throw new RuntimeException("Error calculating hash", err);
        }
    }
}
