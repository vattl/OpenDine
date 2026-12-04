package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.annotation.PreDestroy;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/saas/v1/ai")
public class MerchantCapabilityController {
    private static final long SSE_TIMEOUT_MS = 180_000L;
    private final TenantContextResolver tenants;
    private final CapabilityRegistry registry;
    private final MerchantModelAdapter model;
    private final MerchantCommandService commands;
    private final MerchantConversationService conversations;
    private final ExecutorService streamExecutor = Executors.newFixedThreadPool(12, r -> {
        Thread t = new Thread(r, "saas-ai-sse");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdownStreamExecutor() {
        streamExecutor.shutdownNow();
    }

    public MerchantCapabilityController(TenantContextResolver tenants, CapabilityRegistry registry,
                                        MerchantModelAdapter model, MerchantCommandService commands, MerchantConversationService conversations) {
        this.tenants = tenants;
        this.registry = registry;
        this.model = model;
        this.commands = commands;
        this.conversations = conversations;
    }

    @GetMapping("/capabilities")
    public R capabilities(@RequestParam("saasStoreId") Long storeId,
                          @RequestParam(value = "q", required = false) String query, HttpServletRequest request) {
        TenantContext ctx = actor(request, storeId);
        if (query != null && query.length() > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "检索词过长");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("saasStoreId", ctx.getSaasStoreId());
        try {
            List<ObjectNode> visible = registry.discover(ctx, query);
            boolean hasTools = !visible.isEmpty() || (query != null && !query.trim().isEmpty()
                    && !registry.discover(ctx, null).isEmpty());
            data.put("status", registry.enabled() ? "SUPPORTED" : "UNAVAILABLE");
            data.put("modelStatus", hasTools && model.configured(ctx) ? "CONFIGURED" : "UNAVAILABLE");
            data.put("capabilities", visible);
        } catch (DataAccessException unavailable) {
            data.put("status", "UNAVAILABLE");
            data.put("modelStatus", "UNAVAILABLE");
            data.put("capabilities", Collections.emptyList());
        }
        return R.ok().put("data", data);
    }

    @PostMapping("/commands/resolve")
    public R resolve(@RequestParam("saasStoreId") Long storeId, @RequestBody JsonNode body, HttpServletRequest request) {
        TenantContext ctx = actor(request, storeId);
        return R.ok().put("data", commands.resolve(ctx, text(body)));
    }

    @PostMapping(value = "/commands/resolve/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter resolveStream(@RequestParam("saasStoreId") Long storeId, @RequestBody JsonNode body,
                                    HttpServletRequest request, HttpServletResponse response) {
        TenantContext ctx = actor(request, storeId);
        String prompt = text(body);
        prepareSseResponse(response);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        AtomicBoolean closed = bindLifecycle(emitter);
        streamExecutor.submit(() -> runStream(emitter, closed,
                listener -> commands.resolve(ctx, prompt, listener)));
        return emitter;
    }

    @PostMapping("/conversations")
    public R start(@RequestParam("saasStoreId") Long storeId,@RequestBody(required=false) JsonNode body,HttpServletRequest request) {
        TenantContext ctx=actor(request,storeId);
        if(body!=null && (!body.isObject() || body.size()!=0)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"创建会话无需参数");
        return R.ok().put("data",conversations.open(ctx));
    }

    @PostMapping("/conversations/{id}/messages")
    public R message(@RequestParam("saasStoreId") Long storeId,@PathVariable("id") String id,@RequestBody JsonNode body,HttpServletRequest request) {
        TenantContext ctx=actor(request,storeId);
        return R.ok().put("data",conversations.message(ctx,id,text(body)));
    }

    @PostMapping(value = "/conversations/{id}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter messageStream(@RequestParam("saasStoreId") Long storeId, @PathVariable("id") String id,
                                    @RequestBody JsonNode body, HttpServletRequest request, HttpServletResponse response) {
        TenantContext ctx = actor(request, storeId);
        String prompt = text(body);
        prepareSseResponse(response);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        AtomicBoolean closed = bindLifecycle(emitter);
        streamExecutor.submit(() -> runStream(emitter, closed,
                listener -> conversations.message(ctx, id, prompt, listener)));
        return emitter;
    }

    private static void prepareSseResponse(HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-cache, no-transform");
            response.setHeader("X-Accel-Buffering", "no");
            response.setCharacterEncoding("UTF-8");
        }
    }

    private static AtomicBoolean bindLifecycle(SseEmitter emitter) {
        AtomicBoolean closed = new AtomicBoolean(false);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(ex -> closed.set(true));
        return closed;
    }

    private interface StreamAction {
        ObjectNode execute(java.util.function.Consumer<ObjectNode> progressListener);
    }

    private static void runStream(SseEmitter emitter, AtomicBoolean closed, StreamAction action) {
        try {
            ObjectNode hello = MerchantModelAdapter.JSON.createObjectNode()
                    .put("key", "connect")
                    .put("phase", "thinking")
                    .put("status", "completed")
                    .put("title", "已连接 AI 经营参谋")
                    .put("ts", System.currentTimeMillis());
            sendSseEvent(emitter, closed, "progress", hello);

            ObjectNode result = action.execute(ev -> sendSseEvent(emitter, closed, "progress", ev));
            sendSseEvent(emitter, closed, "done", result);
            if (!closed.getAndSet(true)) {
                emitter.complete();
            }
        } catch (ResponseStatusException rse) {
            ObjectNode err = MerchantModelAdapter.JSON.createObjectNode()
                    .put("code", rse.getStatus().value())
                    .put("msg", rse.getReason() != null ? rse.getReason() : "请求失败");
            sendSseEvent(emitter, closed, "error", err);
            if (!closed.getAndSet(true)) {
                emitter.complete();
            }
        } catch (RuntimeException ex) {
            ObjectNode err = MerchantModelAdapter.JSON.createObjectNode()
                    .put("code", 500)
                    .put("msg", "AI 经营助手暂时不可用，请稍后重试");
            sendSseEvent(emitter, closed, "error", err);
            if (!closed.getAndSet(true)) {
                emitter.complete();
            }
        }
    }

    private static void sendSseEvent(SseEmitter emitter, AtomicBoolean closed, String eventName, ObjectNode payload) {
        if (closed.get() || payload == null) return;
        try {
            emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(MerchantModelAdapter.JSON.writeValueAsString(payload), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ignored) {
            closed.set(true);
        }
    }

    private static String text(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("text").isTextual())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求仅支持 text 字段");
        return body.get("text").textValue();
    }

    @GetMapping("/store-profile")
    public R profile(@RequestParam("saasStoreId") Long storeId, HttpServletRequest request) {
        TenantContext ctx = actor(request, storeId);
        registry.requireCurrent(ctx, "store.profile.read", null);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("saasStoreId", ctx.getSaasStoreId());
        data.put("sourceMode", ctx.getSourceMode());
        data.put("timezone", ctx.getTimezone());
        data.put("settleTime", ctx.getSettleTime());
        return R.ok().put("data", data);
    }

    private TenantContext actor(HttpServletRequest request, Long storeId) {
        Object id = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (!(id instanceof Number)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        if (storeId == null || storeId <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择门店");
        Integer headerShopId = parsePositiveHeaderInt(request, "X-Shop-Id");
        TenantContext ctx = headerShopId == null
                ? tenants.resolveForAdmin(((Number) id).intValue(), storeId, null)
                : tenants.resolveForAdmin(((Number) id).intValue(), storeId, headerShopId);
        CapabilityRegistry.requireScope(ctx);
        if (!storeId.equals(ctx.getSaasStoreId())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "门店未授权");
        return ctx;
    }

    private static Integer parsePositiveHeaderInt(HttpServletRequest request, String name) {
        if (request == null) return null;
        String raw = request.getHeader(name);
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @ExceptionHandler(TenantAccessDeniedException.class)
    public org.springframework.http.ResponseEntity<R> denied(TenantAccessDeniedException e) {
        int status = e.getCode() == 401 ? 401 : 403;
        return org.springframework.http.ResponseEntity.status(status).body(R.error(status, "无权访问所选门店"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<R> invalid(ResponseStatusException e) {
        return org.springframework.http.ResponseEntity.status(e.getStatus()).body(R.error(e.getStatus().value(), e.getReason()));
    }
}
