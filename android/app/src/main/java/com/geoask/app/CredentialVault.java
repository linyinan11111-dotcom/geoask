package com.geoask.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** Settings stay in app-private storage, encrypted with a non-exportable device key. */
final class CredentialVault {
    private static final String ALIAS="geoask.connection.v1";
    private final SharedPreferences preferences;
    CredentialVault(Context context){preferences=context.getSharedPreferences("connection",Context.MODE_PRIVATE);}
    private SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(!store.containsAlias(ALIAS)) {
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            generator.generateKey();
        }
        return (SecretKey)store.getKey(ALIAS,null);
    }
    void save(JSONObject data) throws Exception {
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key());
        byte[] iv=c.getIV(),ciphertext=c.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
        ByteBuffer bytes=ByteBuffer.allocate(1+iv.length+ciphertext.length).put((byte)iv.length).put(iv).put(ciphertext);
        if(!preferences.edit().putString("encrypted",Base64.encodeToString(bytes.array(),Base64.NO_WRAP)).commit())
            throw new Exception("Storage failed");
    }
    JSONObject load() throws Exception {
        String encoded=preferences.getString("encrypted",null);if(encoded==null)return null;
        ByteBuffer data=ByteBuffer.wrap(Base64.decode(encoded,Base64.NO_WRAP)); int n=data.get()&255;
        if(n!=12||data.remaining()<n+16)throw new Exception("Invalid encrypted profile");
        byte[] iv=new byte[n];data.get(iv);byte[] bytes=new byte[data.remaining()];data.get(bytes);
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,iv));
        return new JSONObject(new String(c.doFinal(bytes),StandardCharsets.UTF_8));
    }
    void clear() throws Exception {
        if(!preferences.edit().clear().commit())throw new Exception("Storage failed");
    }
}
