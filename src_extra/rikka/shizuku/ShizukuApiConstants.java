package rikka.shizuku;

/**
 * Shizuku API 协议常量。
 *
 * 官方 Shizuku 13 的 Bundle key 带 "shizuku:" 前缀，不是裸的
 * "package_name" / "api_version"。用裸 key 时，服务端 attachApplication
 * 读不到包名会直接 return，客户端却以为 attach 成功，随后
 * checkSelfPermission 就报 Not an attached client。
 */
public class ShizukuApiConstants {

    public static final int SERVER_VERSION = 13;

    public static final int SERVER_PATCH_VERSION = 6;

    // 官方 13 协议 key
    public static final String ATTACH_APPLICATION_API_VERSION = "shizuku:attach-api-version";
    public static final String ATTACH_APPLICATION_PACKAGE_NAME = "shizuku:attach-package-name";

    public static final String BIND_APPLICATION_PERMISSION_GRANTED = "shizuku:attach-reply-permission-granted";
    public static final String BIND_APPLICATION_SERVER_PATCH_VERSION = "shizuku:attach-reply-patch-version";
    public static final String BIND_APPLICATION_SERVER_SECONTEXT = "shizuku:attach-reply-secontext";
    public static final String BIND_APPLICATION_SERVER_UID = "shizuku:attach-reply-uid";
    public static final String BIND_APPLICATION_SERVER_VERSION = "shizuku:attach-reply-version";
    public static final String BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE = "shizuku:attach-reply-should-show-request-permission-rationale";

    public static final String REQUEST_PERMISSION_REPLY_ALLOWED = "shizuku:request-permission-reply-allowed";
    public static final String REQUEST_PERMISSION_REPLY_IS_ONETIME = "shizuku:request-permission-reply-is-onetime";

    // 兼容旧版 / 部分内置核心的裸 key，只用于双写和读取兜底
    public static final String LEGACY_ATTACH_APPLICATION_API_VERSION = "api_version";
    public static final String LEGACY_ATTACH_APPLICATION_PACKAGE_NAME = "package_name";
    public static final String LEGACY_BIND_APPLICATION_PERMISSION_GRANTED = "permission_granted";
    public static final String LEGACY_BIND_APPLICATION_SERVER_PATCH_VERSION = "server_patch_version";
    public static final String LEGACY_BIND_APPLICATION_SERVER_SECONTEXT = "server_secontext";
    public static final String LEGACY_BIND_APPLICATION_SERVER_UID = "server_uid";
    public static final String LEGACY_BIND_APPLICATION_SERVER_VERSION = "server_version";
    public static final String LEGACY_BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE = "should_show_request_permission_rationale";
    public static final String LEGACY_REQUEST_PERMISSION_REPLY_ALLOWED = "allowed";

    /** ShizukuBinderWrapper 转发 transact 用 */
    public static final int BINDER_TRANSACTION_transact = 1;
    public static final String BINDER_DESCRIPTOR = "moe.shizuku.server.IShizukuService";

    /** UserService 参数 */
    public static final String USER_SERVICE_ARG_COMPONENT = "shizuku:user-service-arg-component";
    public static final String USER_SERVICE_ARG_DEBUGGABLE = "shizuku:user-service-arg-debuggable";
    public static final String USER_SERVICE_ARG_VERSION_CODE = "shizuku:user-service-arg-version-code";
    public static final String USER_SERVICE_ARG_DAEMON = "shizuku:user-service-arg-daemon";
    public static final String USER_SERVICE_ARG_USE_32_BIT_APP_PROCESS = "shizuku:user-service-arg-use-32-bit-app-process";
    public static final String USER_SERVICE_ARG_PROCESS_NAME = "shizuku:user-service-arg-process-name";
    public static final String USER_SERVICE_ARG_TAG = "shizuku:user-service-arg-tag";
    public static final String USER_SERVICE_ARG_REMOVE = "shizuku:user-service-remove";
    public static final String USER_SERVICE_ARG_NO_CREATE = "shizuku:user-service-arg-no-create";
    public static final String USER_SERVICE_ARG_TOKEN = "shizuku:user-service-arg-token";
}
