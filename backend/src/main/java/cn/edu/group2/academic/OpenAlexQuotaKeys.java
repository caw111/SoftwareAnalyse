package cn.edu.group2.academic;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class OpenAlexQuotaKeys {
    private static final int NONCE_BYTES = 12;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec master;

    OpenAlexQuotaKeys(@Value("${OPENALEX_QUOTA_MASTER_KEY:}") String encoded) {
        if (encoded.isBlank()) {
            master = null;
            return;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length != 32) throw new IllegalArgumentException();
            master = new SecretKeySpec(bytes,"AES");
            Arrays.fill(bytes,(byte)0);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("OpenAlex 额度主密钥须为 Base64 编码的 32 字节随机密钥");
        }
    }

    String seal(String account, String key) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE,account,nonce).doFinal(key.getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length+encrypted.length)
                .put(nonce).put(encrypted).array());
        } catch (GeneralSecurityException e) { throw unavailable(); }
    }

    String open(String account, String sealed) {
        try {
            byte[] data = Base64.getDecoder().decode(sealed);
            if (data.length <= NONCE_BYTES+16) throw unavailable();
            byte[] nonce = Arrays.copyOf(data,NONCE_BYTES);
            return new String(cipher(Cipher.DECRYPT_MODE,account,nonce)
                .doFinal(data,NONCE_BYTES,data.length-NONCE_BYTES),StandardCharsets.US_ASCII);
        } catch (GeneralSecurityException | IllegalArgumentException e) { throw unavailable(); }
    }

    private Cipher cipher(int mode, String account, byte[] nonce) throws GeneralSecurityException {
        if (master == null) throw unavailable();
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode,master,new GCMParameterSpec(128,nonce));
        cipher.updateAAD(account.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
    private static ApiException unavailable() {
        return new ApiException(503,"KEY_UNAVAILABLE","成员额度密钥暂不可用，请联系管理员检查服务器主密钥");
    }
}
