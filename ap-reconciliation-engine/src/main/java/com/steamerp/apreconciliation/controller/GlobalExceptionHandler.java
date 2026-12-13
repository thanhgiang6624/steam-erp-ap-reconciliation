package com.steamerp.apreconciliation.controller;

import com.steamerp.apreconciliation.dto.ApiEnvelope;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiEnvelope<Object>> handleException(Exception ex) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiEnvelope.fail(
                        "ERR_INTERNAL_SERVER",
                        "Đã xảy ra lỗi xử lý trên hệ thống đối soát AP.",
                        List.of(new ApiEnvelope.ApiErrorDetail("error", ex.getMessage()))));
    }
}
