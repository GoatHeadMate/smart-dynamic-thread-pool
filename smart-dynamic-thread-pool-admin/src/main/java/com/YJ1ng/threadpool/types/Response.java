package com.YJ1ng.threadpool.types;

import java.io.Serializable;

/**
 * 统一响应包装。
 */
public class Response<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private String code;
    private String info;
    private T data;

    public Response() {
    }

    public Response(String code, String info, T data) {
        this.code = code;
        this.info = info;
        this.data = data;
    }

    public static <T> Response<T> success(T data) {
        return new Response<T>(Code.SUCCESS.code, Code.SUCCESS.info, data);
    }

    public static <T> Response<T> error() {
        return new Response<T>(Code.UN_ERROR.code, Code.UN_ERROR.info, null);
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getInfo() {
        return info;
    }

    public void setInfo(String info) {
        this.info = info;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public enum Code {
        SUCCESS("0000", "调用成功"),
        UN_ERROR("0001", "调用失败"),
        ILLEGAL_PARAMETER("0002", "非法参数");

        private final String code;
        private final String info;

        Code(String code, String info) {
            this.code = code;
            this.info = info;
        }

        public String getCode() {
            return code;
        }

        public String getInfo() {
            return info;
        }
    }
}
