import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Public-only opt-in build gate. Bounded stdin, constant stdout; never echoes the input. */
public class ValidateUpdatePublisherKey {
    private static final Pattern BASE64_P256 = Pattern.compile("[A-Za-z0-9+/]{122}==");
    private static final byte[] PREFIX = HexFormat.of().parseHex(
            "3059301306072a8648ce3d020106082a8648ce3d03010703420004");

    static boolean valid(String encoded) {
        if (!BASE64_P256.matcher(encoded).matches()) return false;
        try {
            byte[] der = Base64.getDecoder().decode(encoded);
            if (der.length != 91 || !Arrays.equals(Arrays.copyOf(der, PREFIX.length), PREFIX) ||
                    !Base64.getEncoder().encodeToString(der).equals(encoded)) return false;
            if (!(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der)) instanceof ECPublicKey key) ||
                    !Arrays.equals(key.getEncoded(), der) ||
                    !(key.getParams().getCurve().getField() instanceof ECFieldFp field)) return false;
            var curve = key.getParams().getCurve();
            var x = key.getW().getAffineX();
            var y = key.getW().getAffineY();
            var prime = field.getP();
            return x != null && y != null && x.signum() >= 0 && y.signum() >= 0 &&
                    x.compareTo(prime) < 0 && y.compareTo(prime) < 0 &&
                    y.multiply(y).mod(prime).equals(
                        x.multiply(x).multiply(x).add(curve.getA().multiply(x)).add(curve.getB()).mod(prime));
        } catch (Exception invalid) { return false; }
    }

    public static void main(String[] args) {
        boolean accepted = false;
        try {
            byte[] input = System.in.readNBytes(125);
            accepted = input.length == 124 && valid(new String(input, StandardCharsets.US_ASCII));
        } catch (Exception invalid) { /* no property or diagnostics echoed */ }
        System.out.print(accepted ? "VALID\n" : "INVALID\n");
    }
}
