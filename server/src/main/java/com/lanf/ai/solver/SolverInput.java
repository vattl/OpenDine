package com.lanf.ai.solver;

import com.lanf.ai.dto.AiMenuSnapshotDTO;
import com.lanf.ai.dto.DinerMemberDTO;
import com.lanf.ai.entity.StoreSolverStrategyConfig;
import lombok.Data;

import java.util.List;
import java.util.Set;

@Data
public class SolverInput {
    private int party_size;
    private int budget_fen;
    private String strategy; // balanced, budget_first, satiety_first, high_protein, relieve_grill, profit_max, late_night_pub
    private String solver_mode; // BALANCED, PROFIT_MAX, RELIEVE_GRILL, LATE_NIGHT_PUB
    private Integer current_grill_backlog_skewers;
    private StoreSolverStrategyConfig strategy_config;
    private List<String> table_goals;
    private List<DinerMemberDTO> members;
    private List<AiMenuSnapshotDTO.AiMenuItemDTO> menu_items;
    private String menu_version;
    private Set<Integer> excluded_dish_ids;
}
