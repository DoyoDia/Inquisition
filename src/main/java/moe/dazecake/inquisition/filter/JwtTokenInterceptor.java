package moe.dazecake.inquisition.filter;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.annotation.Login;
import moe.dazecake.inquisition.annotation.ProKey;
import moe.dazecake.inquisition.annotation.ProUserLogin;
import moe.dazecake.inquisition.annotation.UserLogin;
import moe.dazecake.inquisition.mapper.ProUserMapper;
import moe.dazecake.inquisition.model.entity.ProUserEntity;
import moe.dazecake.inquisition.utils.JWTUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Objects;

@Slf4j
@Component
public class JwtTokenInterceptor implements HandlerInterceptor {

    @Resource
    private ProUserMapper proUserMapper;

    @Value("${inquisition.dev_mode:false}")
    private boolean devMode;

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                             @NonNull Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }

        if (devMode) {
            return true;
        }

        String rawHeader = request.getHeader("Authorization");
        String token = null;
        if (rawHeader != null && rawHeader.startsWith("Bearer ") && rawHeader.length() > 7) {
            token = rawHeader.substring(7).trim();
        }

        // ProKey验证
        var proKey = method.getMethod().getAnnotation(ProKey.class);
        if (proKey != null) {
            if (token == null || token.isBlank()) {
                response.setStatus(403);
                return false;
            }
            var proUser = proUserMapper.selectOne(
                    Wrappers.<ProUserEntity>lambdaQuery()
                            .eq(ProUserEntity::getAuthorization, token)
                            .eq(ProUserEntity::getPermission, "pro")
            );
            if (proUser == null) {
                response.setStatus(403);
                return false;
            }
        }

        // 管理员登录验证
        var login = method.getMethod().getAnnotation(Login.class);
        if (login != null) {
            if (token != null && JWTUtils.verifyToken(token) && Objects.equals(JWTUtils.getType(token), "admin")) {
                return true;
            }
            response.setStatus(401);
            return false;
        }

        // 高级用户登录验证
        var proUserLogin = method.getMethod().getAnnotation(ProUserLogin.class);
        if (proUserLogin != null) {
            if (token != null && JWTUtils.verifyToken(token) && Objects.equals(JWTUtils.getType(token), "proUser")) {
                return true;
            }
            response.setStatus(401);
            return false;
        }

        // 用户登录验证
        var userLogin = method.getMethod().getAnnotation(UserLogin.class);
        if (userLogin != null) {
            if (token != null && JWTUtils.verifyToken(token) && Objects.equals(JWTUtils.getType(token), "user")) {
                return true;
            }
            response.setStatus(401);
            return false;
        }

        return true;
    }
}
