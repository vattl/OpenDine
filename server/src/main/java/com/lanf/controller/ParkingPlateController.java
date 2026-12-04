package com.lanf.controller;

import com.lanf.common.ApiException;
import com.lanf.dto.CouponReceiveDTO;
import com.lanf.entity.R;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.service.OriginalParkingRecords;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/parking")
public class ParkingPlateController {
    @Resource
    private OriginalParkingRecords records;

    @PostMapping("/receive")
    public R receiveCoupon(@Validated @RequestBody CouponReceiveDTO dto, HttpServletRequest request) {
        String actor = actor(request);
        String plate = dto.getPlate_number();
        if (plate == null || plate.trim().isEmpty()) return R.error("参数异常，请检查参数");
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("action", "LOOKUP_ONLY");
        result.put("matched", records.matches(actor, plate));
        return R.ok().put("data", result);
    }

    @GetMapping("/list")
    public R list(@RequestParam(required = false) String openid,
                  @RequestParam(required = false, name = "user_id") Long userId,
                  HttpServletRequest request) {
        Map<String,Object> coverage = new LinkedHashMap<>();
        coverage.put("state", "PROVEN_ONLY");
        coverage.put("legacyReviewRequired", true);
        return R.ok().put("list", records.list(actor(request))).put("coverage", coverage);
    }

    @PutMapping("/{id}/default")
    public R setDefault(@PathVariable Long id,
                        @RequestParam(required = false) String openid,
                        @RequestParam(required = false, name = "user_id") Long userId,
                        HttpServletRequest request) {
        records.update(actor(request), id, false);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    public R delete(@PathVariable Long id,
                    @RequestParam(required = false) String openid,
                    @RequestParam(required = false, name = "user_id") Long userId,
                    HttpServletRequest request) {
        records.update(actor(request), id, true);
        return R.ok();
    }

    private String actor(HttpServletRequest request) {
        Object actor = request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID);
        if (!(actor instanceof String) || ((String) actor).isEmpty()) {
            throw new ApiException(401, "LOGIN_REQUIRED", "请重新登录");
        }
        return (String) actor;
    }
}
