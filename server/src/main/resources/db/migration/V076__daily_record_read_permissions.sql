-- 日结记录读写权限分离：允许 daily:view 或 report:view 权限只读查看已日结上下文及对账报表，写操作严格保留 daily:settle
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('*', '/admin/daily/context', 'daily:settle|daily:view|report:view', '日结记录与上下文只读查询'),
('*', '/admin/daily/summary', 'daily:settle|daily:view|report:view', '日结汇总数据查询'),
('*', '/admin/daily/income', 'daily:settle|daily:view|report:view', '日结营收指标查询'),
('*', '/admin/daily/byChannel', 'daily:settle|daily:view|report:view', '日结渠道汇总查询'),
('*', '/admin/daily/grossProfit', 'report:view|daily:view', '日结毛利分析查询'),
('*', '/admin/daily/z-report', 'daily:settle|daily:view|report:view', '日结Z-Report报表查询与导出'),
('*', '/admin/daily/z-reports', 'daily:settle|daily:view|report:view', '历史日结Z-Report列表查询'),
('GET', '/admin/daily/adjustments', 'daily:settle|daily:view|report:view', '日结调整记录列表查询')
ON DUPLICATE KEY UPDATE `permission_code` = VALUES(`permission_code`), `remark` = VALUES(`remark`);
