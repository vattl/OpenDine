package com.lanf.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.User;
import com.lanf.entity.R;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.*;
import java.io.IOException;

/** Shared profile behavior for HTTP and AI callers; identity policy stays at the existing boundary. */
@Service
public class CustomerProfileService {
    private static final Logger log = LoggerFactory.getLogger(CustomerProfileService.class);
    @Autowired private IUserService userService;
    @Autowired private ICouponService CouponService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private com.lanf.security.MemberAssetAccess memberAssets;
    @Value("${avatarImgsFilePath}") private String avatarImgsFilePath;
    /**
     * 更新用户信息接口（昵称和头像）
     */
    public R updateUser(User userInfo) {
        try {
            // 参数校验：openid和phone不能同时为空
            if ((userInfo.getOpenid() == null || userInfo.getOpenid().trim().isEmpty())) {
                return R.error("用户标识不能为空（openid或phone）");
            }

            // 获取用户（若当前账号已合并，顺着合并链定位活跃主账号，避免合并后无法修改昵称/头像）
            User user = resolveActiveUserByOpenid(userInfo.getOpenid().trim());

            if (user == null) return R.error("用户不存在");

            // 安全边界：禁止通过普通资料接口直接写入或篡改手机号，必须走微信官方 getOfficialPhoneNumber 核验
            if (userInfo.getPhone() != null && !userInfo.getPhone().trim().isEmpty()) {
                String currentNorm = com.lanf.service.support.MemberAssetCoordinator.normalizeMemberPhone(user.getPhone());
                String requestedNorm = com.lanf.service.support.MemberAssetCoordinator.normalizeMemberPhone(userInfo.getPhone());
                if (!Objects.equals(currentNorm, requestedNorm)) {
                    return R.error(403, "手机号仅支持通过微信官方授权绑定，无法手动修改");
                }
            }

            // 处理昵称更新（兼容 nickname 与 name）
            String reqName = null;
            String customNickname = userInfo.getNickname() != null && !userInfo.getNickname().trim().isEmpty()
                    ? userInfo.getNickname().trim()
                    : (userInfo.getName() != null && !userInfo.getName().trim().isEmpty() ? userInfo.getName().trim() : null);
            if (customNickname != null && !customNickname.isEmpty()) {
                reqName = customNickname;
            }

            // 处理生日请求值
            String reqBirthday = null;
            if (userInfo.getBirthday() != null && !userInfo.getBirthday().trim().isEmpty()) {
                reqBirthday = userInfo.getBirthday().trim();
            }

            // 仅当有实际变更字段时，调用底层安全列级更新（phone 参数恒为 null）
            if (reqName != null || reqBirthday != null) {
                boolean ok = userService.updateProfileMetadata(user.getId(), reqName, null, reqBirthday, null);
                if (!ok) {
                    return R.error("更新用户信息失败");
                }
            }

            // 重新查询最新持久化记录返回真实值（包含最新积分）
            User freshUser = userService.getById(user.getId());
            if (freshUser == null) {
                return R.error("用户不存在");
            }

            // 返回更新后的用户信息
            Map<String, Object> result = new HashMap<>();
            result.put("nickname", freshUser.getName());
            result.put("avatar", freshUser.getAvatar());
            result.put("phone", freshUser.getPhone());
            result.put("birthday", freshUser.getBirthday());

            return R.ok().put("data", result);

        } catch (Exception e) {
            log.error("更新用户信息失败 type={}", e.getClass().getSimpleName());
            return R.error("更新用户信息失败");
        }
    }

    /**
     * 更新用户信息接口（昵称和头像）
     */
    public R updateAvatar(
            String phone,
            String nickname,
            String openid,
            MultipartFile avatarFile) {
        try {
            // 参数校验：openid和phone不能同时为空
            if ((openid == null || openid.trim().isEmpty()))  {
                return R.error("用户标识不能为空（openid或phone）");
            }

            // 获取用户（若当前账号已合并，定位到活跃主账号）
            User user = resolveActiveUserByOpenid(openid.trim());

            if (user == null) return R.error("用户不存在");

            // 处理昵称更新
            String reqNickname = (nickname != null && !nickname.trim().isEmpty()) ? nickname.trim() : null;

            // 处理头像上传
            String reqAvatarUrl = null;
            if (avatarFile != null && !avatarFile.isEmpty()) {
                reqAvatarUrl = uploadAvatarFile(avatarFile);
            }

            // 仅当头像或昵称有变更时调用底层列级更新（支持仅头像或仅昵称）
            if (reqNickname != null || reqAvatarUrl != null) {
                boolean ok = userService.updateAvatarAndNickname(user.getId(), reqAvatarUrl, reqNickname);
                if (!ok) {
                    return R.error("更新用户信息失败");
                }
            }

            // 重新查询最新持久化记录返回真实值
            User freshUser = userService.getById(user.getId());
            if (freshUser == null) {
                return R.error("用户不存在");
            }

            // 返回更新后的用户信息
            Map<String, Object> result = new HashMap<>();
            result.put("nickname", freshUser.getName());
            result.put("avatar", freshUser.getAvatar());
            result.put("phone", freshUser.getPhone());

            return R.ok().put("data", result);

        } catch (Exception e) {
            log.error("更新用户信息失败 type={}", e.getClass().getSimpleName());
            return R.error("更新用户信息失败");
        }
    }


    private User resolveActiveUserByOpenid(String openid) {
        User current = userService.getUserByOpenid(openid);
        if (current == null) {
            return null;
        }
        Set<Integer> visited = new HashSet<>();
        int hops = 0;
        while (current.getMerged_into_user_id() != null
                && current.getMerged_into_user_id() > 0
                && hops < com.lanf.service.support.MemberAssetCoordinator.MAX_ALIAS_CHAIN_DEPTH
                && visited.add(current.getId())) {
            User next = userService.getById(current.getMerged_into_user_id());
            if (next == null) {
                break;
            }
            current = next;
            hops++;
        }
        return current;
    }

    // 修改文件上传方法，确保目录存在
    private String uploadAvatarFile(MultipartFile file) throws IOException {
        return com.lanf.service.ImageSafety.storeAvatar(file, avatarImgsFilePath);
    }

    @org.springframework.transaction.annotation.Transactional
    public R getUserInfo(Map<String, String> params){
        String openid = params.get("openid");
        if (openid == null || openid.trim().isEmpty()) {
            return R.error("openid不能为空");
        }
        User user = userService.getUserByOpenid(openid);
        if (user == null) {
            return R.error("用户不存在");
        }
        Map<String, Object> data = objectMapper.convertValue(user, Map.class);
        data.keySet().retainAll(Arrays.asList("id", "openid", "avatar", "name", "phone",
                "birthday", "time", "user_type", "level", "invite_code"));
        data.put("nickname", user.getName());
        int ownerId;
        try {
            ownerId = memberAssets.requireOwner(openid);
        } catch (com.lanf.common.ApiException denied) {
            if (!"MEMBER_ACCESS_REQUIRED".equals(denied.getErrorCode())) throw denied;
            data.put("memberAccessRequired", true);
            return R.ok().put("data", data);
        }
        User owner = Objects.equals(ownerId, user.getId()) ? user : userService.getById(ownerId);
        if (owner == null || owner.getMerged_into_user_id() != null)
            throw new com.lanf.common.ApiException(409, "IDENTITY_STATE_CHANGED", "会员归属已变更");
        data.put("memberAccessRequired", false);
        Map<String,Object> summary = new LinkedHashMap<>();
        summary.put("balance", owner.getBalance());
        summary.put("principal_balance", owner.getPrincipal_balance());
        summary.put("gift_balance", owner.getGift_balance());
        summary.put("points", owner.getPoints());
        summary.put("couponCount", CouponService.getAvailableCouponCount(owner.getOpenid()));
        data.putAll(summary);
        data.put("memberSummary", summary);
        return R.ok().put("data", data);
    }


}
