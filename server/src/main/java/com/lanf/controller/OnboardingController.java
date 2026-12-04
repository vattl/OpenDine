package com.lanf.controller;

import com.lanf.entity.R;
import com.lanf.service.ShopOnboardingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 首次使用收银系统引导接口（免登录公开端点，受 WebAppConfigurer 放行）。
 */
@RestController
@RequestMapping("/onboarding")
public class OnboardingController {

    @Autowired
    private ShopOnboardingService shopOnboardingService;

    /**
     * 查询系统初始化状态（是否已存在管理员与门店、是否允许自助注册开店）。
     */
    @GetMapping("/status")
    public R status() {
        return R.ok().put("data", shopOnboardingService.getOnboardingStatus());
    }

    /**
     * 获取人机算术验证码（用于公开试用注册与企业入驻申请防刷）。
     */
    @GetMapping("/captcha")
    public R captcha() {
        return R.ok().put("data", shopOnboardingService.createCaptcha());
    }

    /**
     * 首次使用自助注册账号并创建初始化门店（系统已有管理员后按 14 天 SaaS 试用租户开通）。
     */
    @PostMapping("/register")
    public R register(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        try {
            return shopOnboardingService.registerAndInitShop(body, request);
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        }
    }

    /**
     * 公开提交企业入驻/定制演示申请（供平台超管后台审核并开通正式租户）。
     */
    @PostMapping("/apply")
    public R apply(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        try {
            return shopOnboardingService.submitApplication(body, request);
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        }
    }
}
