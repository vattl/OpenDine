# Branch Strategy

## 分支

- 稳定线：当前仓库实际生产基线需由管理员确认；未擅自改名。日常使用 `feature/*`、`hotfix/*`，经 PR 合入稳定线。
- V2：`v2/integration`、`v2/feature/*`。
- 发布：`release/*`。

## 同步

V1 修复先进入稳定线并完成发布，再执行 `scripts/check-v1-v2-sync.ps1`，人工审阅待同步提交后合并到 `v2/integration`，解决冲突并运行 V2 回归。禁止自动合并和自动生产部署。

## Worktree 命令（PowerShell）

```powershell
# 在干净且已保存的基线目录执行；当前 dirty 工作区不要直接复用
 git branch v2/integration <stable-commit>
 git worktree add ..\.worktrees\pos-main <stable-branch>
 git worktree add ..\.worktrees\pos-v2 v2/integration
 git worktree add ..\.worktrees\pos-v2-capability -b v2/feature/capability-registry v2/integration
 git worktree add ..\.worktrees\pos-v2-executor -b v2/feature/action-executor v2/integration
 git worktree list
```

本仓库已存在多项工作树；新增工作树前必须确认目标路径不存在且分支未被占用。
