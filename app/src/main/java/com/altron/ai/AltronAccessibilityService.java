package com.altron.ai;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

public class AltronAccessibilityService extends AccessibilityService {

    public static AltronAccessibilityService instance;
    public static volatile boolean pendingWhatsAppSend = false;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!pendingWhatsAppSend || event == null || event.getPackageName() == null) return;

        String pkg = event.getPackageName().toString();
        if ("com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg)) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                if (clickNodeByDescOrId(root, "Send", "com.whatsapp:id/send") ||
                    clickNodeByDescOrId(root, "भेजें", "com.whatsapp.w4b:id/send")) {
                    pendingWhatsAppSend = false;
                }
            }
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
    }

    public boolean clickByText(String targetText) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;

        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(targetText);
        if (nodes != null) {
            for (AccessibilityNodeInfo node : nodes) {
                if (performClickRecursive(node)) return true;
            }
        }
        return findAndClickByContentDesc(root, targetText);
    }

    private boolean clickNodeByDescOrId(AccessibilityNodeInfo root, String desc, String viewId) {
        List<AccessibilityNodeInfo> byId = root.findAccessibilityNodeInfosByViewId(viewId);
        if (byId != null) {
            for (AccessibilityNodeInfo n : byId) {
                if (performClickRecursive(n)) return true;
            }
        }
        return findAndClickByContentDesc(root, desc);
    }

    private boolean findAndClickByContentDesc(AccessibilityNodeInfo node, String desc) {
        if (node == null) return false;
        CharSequence cd = node.getContentDescription();
        if (cd != null && cd.toString().toLowerCase().contains(desc.toLowerCase())) {
            if (performClickRecursive(node)) return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (findAndClickByContentDesc(node.getChild(i), desc)) return true;
        }
        return false;
    }

    private boolean performClickRecursive(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        while (current != null) {
            if (current.isClickable()) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            current = current.getParent();
        }
        return false;
    }

    public boolean typeTextInFocused(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused != null) {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        }
        return false;
    }

    public void scrollScreen(boolean down) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int x = metrics.widthPixels / 2;
        int startY = down ? (int) (metrics.heightPixels * 0.75) : (int) (metrics.heightPixels * 0.25);
        int endY = down ? (int) (metrics.heightPixels * 0.25) : (int) (metrics.heightPixels * 0.75);

        Path path = new Path();
        path.moveTo(x, startY);
        path.lineTo(x, endY);

        GestureDescription.Builder builder = new GestureDescription.Builder();
        builder.addStroke(new GestureDescription.StrokeDescription(path, 0, 280));
        dispatchGesture(builder.build(), null, null);
    }

    public String dumpScreenText() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "Screen khali hai.";
        StringBuilder sb = new StringBuilder();
        extractText(root, sb, 0);
        return sb.length() > 0 ? sb.toString() : "Screen par koi readable text nahi mila.";
    }

    private void extractText(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 25 || sb.length() > 3500) return;
        if (node.getText() != null && node.getText().length() > 0) {
            sb.append(node.getText()).append(" | ");
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            extractText(node.getChild(i), sb, depth + 1);
        }
    }
}
