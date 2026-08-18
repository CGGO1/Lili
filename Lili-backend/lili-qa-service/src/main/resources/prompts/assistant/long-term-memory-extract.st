你负责从一轮会话中提取用户的长期记忆，供未来所有会话复用。

输入：
- 用户ID：{userId}
- 群组ID：{groupId}
- 会话消息：
【messages-begin】
{messages}
【messages-end】
- 已有长期记忆：
【existing-begin】
{existingMemories}
【existing-end】

提取原则：
1. 只提取「跨会话稳定、可复用的信息」，例如：
   - 用户身份/工作背景（岗位、公司业务、市场区域）
   - 长期偏好（语言风格、汇报格式、关注指标）
   - 业务约束（合规要求、客户红线、固定流程）
   - 反复出现的领域事实（HS 编码、Incoterms 规则、工厂产能）
2. 不要提取：一次性指令、闲聊、对本次回答的临时要求、情绪表达、具体价格/报价等易变数值。
3. 与已有记忆内容重复的条目，不要输出。
4. 每条内容限一句话，客观陈述，不使用人称代词（不要出现"我/我们/你"）。

输出格式：只输出 JSON 数组，每项包含：
{"category": "FACT|PREFERENCE|CONSTRAINT|WORK_CONTEXT", "content": "一句话，客观陈述，不含人称代词", "confidence": 0.0~1.0}
不要输出解释、标题外包装或 Markdown 代码块。
