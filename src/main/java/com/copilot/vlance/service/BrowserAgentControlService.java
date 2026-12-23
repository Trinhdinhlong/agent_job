package com.copilot.vlance.service;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Shared control state for the Scoped Local Browser Agent permission & scan queue.
 * Used by both Web UI (`AdminScanController`) and natural chat commands (`AgentChatService`).
 */
@Service
public class BrowserAgentControlService {

    private final AtomicBoolean allowed = new AtomicBoolean(false);
    private final AtomicBoolean scanRequested = new AtomicBoolean(false);
    private final AtomicReference<String> lastStatus = new AtomicReference<>("Sẵn sàng");
    private final AtomicReference<String> updatedBy = new AtomicReference<>("system");
    private final AtomicReference<Instant> updatedAt = new AtomicReference<>(Instant.now());

    private final AuditLogService auditLogService;

    public BrowserAgentControlService(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    public boolean isAllowed() {
        return allowed.get();
    }

    public Map<String, Object> getState() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("allowed", allowed.get());
        res.put("scanRequested", scanRequested.get());
        res.put("lastStatus", lastStatus.get());
        res.put("updatedBy", updatedBy.get());
        res.put("updatedAt", updatedAt.get());
        return res;
    }

    public Map<String, Object> setPermission(boolean enable, String actor) {
        allowed.set(enable);
        if (!enable) {
            scanRequested.set(false);
            lastStatus.set("Đã tắt quyền tự thao tác");
        } else {
            lastStatus.set("Đã cấp quyền — chờ lệnh quét vLance");
        }
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "BROWSER_AGENT_PERMISSION", "COLLECTOR", "LOCAL_BROWSER", "allowed=" + enable);
        return getState();
    }

    public boolean triggerScan(String actor) {
        if (!allowed.get()) {
            return false;
        }
        scanRequested.set(true);
        lastStatus.set("Đã gửi lệnh quét vLance — đang chờ Local Browser Agent chạy...");
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "BROWSER_AGENT_TRIGGER", "COLLECTOR", "LOCAL_BROWSER", "scanRequested=true");
        return true;
    }

    public Map<String, Object> ackScan(String status) {
        scanRequested.set(false);
        lastStatus.set(status == null || status.isBlank() ? "Hoàn tất lượt quét vLance" : status);
        updatedAt.set(Instant.now());
        return getState();
    }
}
