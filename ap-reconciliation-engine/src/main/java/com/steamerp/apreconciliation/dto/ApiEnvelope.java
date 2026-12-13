package com.steamerp.apreconciliation.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class ApiEnvelope<T> {

    private static final DateTimeFormatter ISO_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    @JsonProperty("success")
    private boolean success;

    @JsonProperty("code")
    private String code;

    @JsonProperty("message")
    private String message;

    @JsonProperty("data")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private T data;

    @JsonProperty("errors")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<ApiErrorDetail> errors;

    @JsonProperty("timestamp")
    private String timestamp;

    public ApiEnvelope() {
        this.timestamp = ISO_UTC.format(Instant.now());
    }

    public static <T> ApiEnvelope<T> ok(String code, String message, T data) {
        ApiEnvelope<T> env = new ApiEnvelope<>();
        env.setSuccess(true);
        env.setCode(code);
        env.setMessage(message);
        env.setData(data);
        return env;
    }

    public static <T> ApiEnvelope<T> fail(String code, String message, List<ApiErrorDetail> errors) {
        ApiEnvelope<T> env = new ApiEnvelope<>();
        env.setSuccess(false);
        env.setCode(code);
        env.setMessage(message);
        env.setErrors(errors);
        return env;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public List<ApiErrorDetail> getErrors() {
        return errors;
    }

    public void setErrors(List<ApiErrorDetail> errors) {
        this.errors = errors;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public static class ApiErrorDetail {
        @JsonProperty("field")
        private String field;

        @JsonProperty("detail")
        private String detail;

        public ApiErrorDetail() {
        }

        public ApiErrorDetail(String field, String detail) {
            this.field = field;
            this.detail = detail;
        }

        public String getField() {
            return field;
        }

        public void setField(String field) {
            this.field = field;
        }

        public String getDetail() {
            return detail;
        }

        public void setDetail(String detail) {
            this.detail = detail;
        }
    }
}
