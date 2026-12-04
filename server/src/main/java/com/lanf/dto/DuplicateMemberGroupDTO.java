package com.lanf.dto;

import com.lanf.entity.User;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DuplicateMemberGroupDTO {
    private String phone;
    private Integer duplicateCount;
    private BigDecimal totalBalance;
    private Integer totalPoints;
    private List<User> accounts;
}
