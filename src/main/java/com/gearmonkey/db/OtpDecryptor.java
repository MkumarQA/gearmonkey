package com.gearmonkey.db;

import com.gearmonkey.utils.Env;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class OtpDecryptor {


    public static String decrypt(String cipherText) throws Exception {
        byte[] key = Env.get("OTP_DECRYPT_KEY").getBytes(StandardCharsets.UTF_8);                 // key.encode("utf-8")
        byte[] raw = Base64.getDecoder().decode(cipherText.trim());        // b64decode(ciphertext)
        byte[] iv = new byte[16];                                          // b"\x00" * 16

        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");        // AES-CBC + PKCS7 unpadding
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return new String(cipher.doFinal(raw), StandardCharsets.UTF_8);    // .decode("utf-8")
    }
}