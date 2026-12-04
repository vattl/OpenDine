package com.lanf.controller.admin;

import com.lanf.dto.TestDataIsolateDTO;
import com.lanf.dto.TestDataOperationRequest;
import com.lanf.dto.TestDataPreviewDTO;
import com.lanf.entity.R;
import com.lanf.entity.TestDataIsolationLog;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.service.ITestDataIsolationService;
import com.lanf.util.AdminShopRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * 测试数据一键隔离与日结/交班财务排除管理接口 (WI-093)
 */
@Slf4j
@RestController
@RequestMapping("/admin/test-data")
public class AdminTestDataController {

    @Autowired
    private ITestDataIsolationService testDataIsolationService;

    @Autowired(required = false)
    private AdminShopScopeGuard adminShopScopeGuard;

    /**
     * 预检候选测试订单与财务影响
     */
    @PostMapping("/preview")
    public R preview(@RequestBody(required = false) TestDataOperationRequest request,
                     @RequestParam(value = "shopId", required = false) Integer queryShopId,
                     HttpServletRequest httpRequest) {
        Integer shopId = resolveShopId(queryShopId, httpRequest);
        TestDataPreviewDTO preview = testDataIsolationService.previewCandidates(shopId, request);
        return R.ok().put("data", preview);
    }

    /**
     * 批量隔离测试订单（仅分类；会员资产退款请求在写入前拒绝）
     */
    @PostMapping("/isolate")
    public R isolate(@RequestBody(required = false) TestDataOperationRequest request,
                     @RequestParam(value = "shopId", required = false) Integer queryShopId,
                     HttpServletRequest httpRequest) {
        Integer shopId = resolveShopId(queryShopId, httpRequest);
        Integer adminId = resolveAdminId(httpRequest);
        String operatorName = httpRequest.getHeader("X-Operator-Name");
        TestDataIsolateDTO result = testDataIsolationService.isolateTestData(
                shopId, request, adminId, operatorName != null ? operatorName : "ADMIN");
        return R.ok().put("data", result);
    }

    /**
     * 批量恢复测试订单至正常财务统计
     */
    @PostMapping("/restore")
    public R restore(@RequestBody TestDataOperationRequest request,
                     @RequestParam(value = "shopId", required = false) Integer queryShopId,
                     HttpServletRequest httpRequest) {
        Integer shopId = resolveShopId(queryShopId, httpRequest);
        Integer adminId = resolveAdminId(httpRequest);
        String operatorName = httpRequest.getHeader("X-Operator-Name");
        TestDataIsolateDTO result = testDataIsolationService.restoreTestData(
                shopId, request, adminId, operatorName != null ? operatorName : "ADMIN");
        return R.ok().put("data", result);
    }

    /**
     * 单笔订单测试标记切换
     */
    @PostMapping("/mark-single")
    public R markSingle(@RequestBody TestDataOperationRequest request,
                        @RequestParam(value = "shopId", required = false) Integer queryShopId,
                        HttpServletRequest httpRequest) {
        Integer shopId = resolveShopId(queryShopId, httpRequest);
        Integer adminId = resolveAdminId(httpRequest);
        String operatorName = httpRequest.getHeader("X-Operator-Name");
        TestDataIsolateDTO result = testDataIsolationService.markSingleOrder(
                shopId, request, adminId, operatorName != null ? operatorName : "ADMIN");
        return R.ok().put("data", result);
    }

    /**
     * 查询测试数据隔离审计日志
     */
    @GetMapping("/logs")
    public R listLogs(@RequestParam(value = "shopId", required = false) Integer queryShopId,
                      @RequestParam(value = "limit", required = false, defaultValue = "20") Integer limit,
                      HttpServletRequest httpRequest) {
        Integer shopId = resolveShopId(queryShopId, httpRequest);
        List<TestDataIsolationLog> logs = testDataIsolationService.listIsolationLogs(shopId, limit);
        return R.ok().put("data", logs);
    }

    private Integer resolveShopId(Integer requestedShopId, HttpServletRequest request) {
        if (adminShopScopeGuard != null) {
            int[] holder = new int[1];
            R guardR = adminShopScopeGuard.resolveTargetShopId(requestedShopId, holder);
            if (guardR == null && holder[0] > 0) {
                return holder[0];
            }
        }
        if (requestedShopId != null && requestedShopId > 0) {
            return requestedShopId;
        }
        Integer reqShop = AdminShopRequest.getResolvedShopId(request);
        return (reqShop != null && reqShop > 0) ? reqShop : 1;
    }

    private Integer resolveAdminId(HttpServletRequest request) {
        if (request == null) {
            return 1;
        }
        Object attr = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (attr instanceof Integer) {
            return (Integer) attr;
        }
        String header = request.getHeader("X-Admin-Id");
        if (header != null && !header.trim().isEmpty()) {
            try {
                return Integer.parseInt(header.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return 1;
    }
}
