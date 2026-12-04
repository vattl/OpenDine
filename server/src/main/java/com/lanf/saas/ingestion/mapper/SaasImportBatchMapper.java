package com.lanf.saas.ingestion.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.saas.ingestion.entity.SaasImportBatch;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SaasImportBatchMapper extends BaseMapper<SaasImportBatch> {
}
