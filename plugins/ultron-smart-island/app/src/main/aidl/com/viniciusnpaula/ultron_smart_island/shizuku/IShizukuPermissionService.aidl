package com.viniciusnpaula.ultron_smart_island.shizuku;

interface IShizukuPermissionService {
    void destroy() = 16777114;
    String grantAllPermissions(String packageName, String accessibilityComponent, String notificationListenerComponent) = 1;
    String setHeadsUpEnabled(boolean enabled) = 2;
}
