package moe.dazecake.inquisition.config;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.utils.Result;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<String> handleNoResource(NoResourceFoundException ex) {
        return Result.notFound("Not Found");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result<String> handleUnreadableBody(HttpMessageNotReadableException ex, HttpServletRequest request) {
        String uri = request != null ? request.getRequestURI() : "";
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        // Lua cjson encodes an empty table as [] occasionally on /heartBeat; keep logs clean
        if ("/heartBeat".equals(uri) && msg.contains("START_ARRAY")) {
            log.debug("【心跳空数组忽略】 uri={} msg={}", uri, msg);
        } else {
            log.warn("【请求解析失败】 uri={} msg={}", uri, msg);
        }
        return Result.paramError("请求体 JSON 格式错误");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<String> handleValidation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .orElse("参数校验失败");
        return Result.paramError(msg);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Result<String> handleIllegalArgument(IllegalArgumentException ex) {
        return Result.paramError(ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public Result<String> handleGeneralException(Exception ex) {
        log.error("【系统异常】", ex);
        return Result.failed("服务器内部错误");
    }
}
