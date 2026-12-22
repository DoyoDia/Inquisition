package moe.dazecake.inquisition.utils;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.AdminEntity;
import moe.dazecake.inquisition.model.entity.ProUserEntity;

import java.util.Date;

public class JWTUtils {

    public static volatile String SECRET = "inquisition-default-secret";

    private static final long EXPIRATION = 1000L * 60 * 60 * 24 * 30;

    public static String generateTokenForAdmin(AdminEntity adminEntity) {
        JWTCreator.Builder builder = JWT.create();
        builder.withClaim("id", adminEntity.getId())
                .withClaim("username", adminEntity.getUsername())
                .withClaim("permission", adminEntity.getPermission())
                .withClaim("type", "admin")
                .withExpiresAt(new Date(System.currentTimeMillis() + EXPIRATION));
        return builder.sign(Algorithm.HMAC256(SECRET));
    }

    public static String generateTokenForUser(AccountEntity accountEntity) {
        JWTCreator.Builder builder = JWT.create();
        builder.withClaim("id", accountEntity.getId())
                .withClaim("account", accountEntity.getAccount())
                .withClaim("type", "user")
                .withExpiresAt(new Date(System.currentTimeMillis() + EXPIRATION));
        return builder.sign(Algorithm.HMAC256(SECRET));
    }

    public static String generateTokenForProUser(ProUserEntity proUserEntity) {
        JWTCreator.Builder builder = JWT.create();
        builder.withClaim("id", proUserEntity.getId())
                .withClaim("username", proUserEntity.getUsername())
                .withClaim("type", "proUser")
                .withExpiresAt(new Date(System.currentTimeMillis() + EXPIRATION));
        return builder.sign(Algorithm.HMAC256(SECRET));
    }

    public static boolean verifyToken(String token) {
        try {
            if (token != null && !token.isBlank()) {
                JWT.require(Algorithm.HMAC256(SECRET)).build().verify(stripBearer(token));
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static String stripBearer(String token) {
        if (token == null) {
            return "";
        }
        String trimmed = token.trim();
        return trimmed.startsWith("Bearer ") ? trimmed.substring(7).trim() : trimmed;
    }

    public static Long getId(String token) {
        return JWT.decode(stripBearer(token)).getClaim("id").asLong();
    }

    public static String getAccount(String token) {
        return JWT.decode(stripBearer(token)).getClaim("account").asString();
    }

    public static String getType(String token) {
        return JWT.decode(stripBearer(token)).getClaim("type").asString();
    }
}
