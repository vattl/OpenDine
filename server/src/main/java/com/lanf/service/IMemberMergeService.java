package com.lanf.service;

import com.lanf.dto.DuplicateMemberGroupDTO;
import com.lanf.dto.MemberMergeResultDTO;
import com.lanf.entity.User;

import java.util.List;

public interface IMemberMergeService {

    /**
     * 查询系统中存在重复手机号的会员分组
     */
    List<DuplicateMemberGroupDTO> getDuplicateMembers();

    /**
     * 合并两个会员账号（将 secondary 资产守恒转移至 primary，次账号置空手机号并安全注销）
     */
    MemberMergeResultDTO mergeUsers(Integer primaryUserId, Integer secondaryUserId, String operator, String reason);

    /**
     * 一键批量治理合并所有重复手机号会员账号
     */
    int mergeAllDuplicates(String operator);

    /**
     * 微信小程序一键授权获取手机号时的防裂变安全绑定与归并
     */
    User bindOrMergeOfficialPhoneNumber(User currentUser, String phoneNumber);
}
