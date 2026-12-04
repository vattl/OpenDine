package com.lanf.saas.ingestion.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.saas.ingestion.entity.SaasImportMapping;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SaasImportMappingMapper extends BaseMapper<SaasImportMapping> {
}
