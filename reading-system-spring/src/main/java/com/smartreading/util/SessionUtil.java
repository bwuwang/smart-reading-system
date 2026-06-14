package com.smartreading.util;

import jakarta.servlet.http.HttpSession;

public class SessionUtil {
    public static final String SESSION_UID = "uid";

    public static Long getUserId(HttpSession session) {
        Object v = session.getAttribute(SESSION_UID);
        if (v instanceof Long) return (Long) v;
        if (v instanceof Integer) return ((Integer) v).longValue();
        return null;
    }

    public static void setUserId(HttpSession session, Long uid) {
        session.setAttribute(SESSION_UID, uid);
    }

    public static void clear(HttpSession session) {
        session.removeAttribute(SESSION_UID);
    }
}
