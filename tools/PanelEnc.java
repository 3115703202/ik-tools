import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.SecureRandom;

/**
 * 本地管理页加密器：明文 HTML -> assets/ik_panel.bin
 * 格式：IKP1 | 版本1 | ivLen12 | 保留2 | iv(12) | (密文||GCM tag16)
 * 用法：java PanelEnc <keyHex64> <plain.html> <out.bin>
 */
public class PanelEnc {
    public static void main(String[] a) throws Exception {
        if (a.length < 3) {
            System.err.println("usage: PanelEnc <keyHex> <in.html> <out.bin>");
            System.exit(2);
        }
        byte[] key = hex(a[0]);
        if (key.length != 32) throw new IllegalArgumentException("key must be 32 bytes");
        byte[] plain = Files.readAllBytes(Paths.get(a[1]));
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain);

        ByteArrayOutputStream o = new ByteArrayOutputStream(ct.length + 20);
        o.write(new byte[]{'I', 'K', 'P', '1'});
        o.write(1);
        o.write(12);
        o.write(0);
        o.write(0);
        o.write(iv);
        o.write(ct);
        Files.write(Paths.get(a[2]), o.toByteArray());
        System.out.println("plain=" + plain.length + "B  blob=" + (ct.length + 20) + "B  -> " + a[2]);
    }

    private static byte[] hex(String s) {
        s = s.replaceAll("[^0-9a-fA-F]", "");
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return r;
    }
}
