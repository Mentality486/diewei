#!/usr/bin/env bash
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
rm -f database/scripts/zz_ref*.sh database/scripts/zz_probe_gw*.sh \
      database/scripts/zz_schema_chk*.sh database/scripts/zz_state*.sh \
      database/scripts/zz_net.sh database/scripts/zz_hdr.sh 2>/dev/null
git add -A
git -c user.name=wangchong -c user.email=wangchong@diewei.local commit -q -m "fix(agent): 补齐第 3 批遗留——并发名额、同名冲突、头像校验、成长档案聚合

- AgentTx 引入 pg_advisory_xact_lock 串行化同租户同用户的名额判定（遗留②）
- ux_agent_user_name 冲突翻译为 1205 而不是 500（遗留③）
- create/update 校验 avatarMediaId 指向可用图片，越权与不存在同为 1801（遗留⑤）
- 成长档案改为从 message/agent_memory/knowledge_document 实时聚合（遗留④⑥）
- smoke_agent.sh 补 29~32 四组断言"
echo "=== result ==="
git log --oneline -2
git status --porcelain | head -5
