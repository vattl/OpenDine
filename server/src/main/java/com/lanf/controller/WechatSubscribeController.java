package com.lanf.controller;

import com.lanf.entity.R;
import com.lanf.service.IWechatSubscribeQuotaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * C端微信订阅消息控制接口（智能决策与授权上报）
 */
@RestController
@RequestMapping("/api/v1/subscribe")
public class WechatSubscribeController {

    @Autowired
    private IWechatSubscribeQuotaService subscribeQuotaService;

    /**
     * 便捷重载（兼容旧单元测试与内部调用）
     */
    public R getPromptDecision(String openid, String scene) {
        return getPromptDecision(openid, scene, null, null, null);
    }

    /**
     * 智能决策：查询当前用户在指定业务场景或业务阶段下是否需要唤起微信订阅弹窗
     * @param openid 微信用户OpenID
     * @param scene 场景编码（支持单个场景，或逗号分隔多场景如 ORDER_PICKUP,ORDER_DELIVERY）
     * @param scenes 场景编码别名参数
     * @param triggerPoint 触发阶段（如 SUBMIT_ORDER, PAY_SUCCESS）
     * @param triggerPointCamel 触发阶段驼峰别名参数
     */
    @GetMapping("/prompt-decision")
    public R getPromptDecision(@RequestAttribute(com.lanf.interceptor.UserIdentityInterceptor.ATTR_USER_OPENID) String openid,
                               @RequestParam(value = "scene", required = false) String scene,
                               @RequestParam(value = "scenes", required = false) String scenes,
                               @RequestParam(value = "trigger_point", required = false) String triggerPoint,
                               @RequestParam(value = "triggerPoint", required = false) String triggerPointCamel) {
        String effectiveScene = scene;
        if (!StringUtils.hasText(effectiveScene)) {
            effectiveScene = scenes;
        } else if (StringUtils.hasText(scenes)) {
            effectiveScene = effectiveScene + "," + scenes;
        }
        String effectiveTriggerPoint = StringUtils.hasText(triggerPoint) ? triggerPoint : triggerPointCamel;
        Map<String, Object> decision = subscribeQuotaService.getPromptDecision(openid, effectiveScene, effectiveTriggerPoint);
        return R.ok().put("data", decision);
    }

    /**
     * 授权回传：小程序前端完成 wx.requestSubscribeMessage 后上报用户勾选结果
     */
    @PostMapping("/report")
    public R reportAuthResult(@RequestBody Map<String, Object> body,
                              @RequestAttribute(com.lanf.interceptor.UserIdentityInterceptor.ATTR_USER_OPENID) String openid) {
        String scene = (String) body.get("scene");
        if (scene == null) {
            scene = (String) body.get("scene_code");
        }
        @SuppressWarnings("unchecked")
        Map<String, String> results = (Map<String, String>) body.get("auth_results");
        if (results == null) {
            @SuppressWarnings("unchecked")
            Map<String, String> alt = (Map<String, String>) body.get("results");
            results = alt;
        }

        Map<String, Object> res = subscribeQuotaService.reportAuthResult(openid, scene, results);
        return R.ok().put("data", res);
    }

    /**
     * 查询用户各场景的剩余订阅配额与台账
     */
    @GetMapping("/quota")
    public R getUserQuota(@RequestAttribute(com.lanf.interceptor.UserIdentityInterceptor.ATTR_USER_OPENID) String openid) {
        Map<String, Object> summary = subscribeQuotaService.getUserQuotaSummary(openid);
        return R.ok().put("data", summary);
    }
}
