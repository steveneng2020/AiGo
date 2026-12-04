-- 71: 记录响应头到达耗时
--
-- ttfbMillis 是「请求发出 → 首个内容 token」的总耗时，里面混了两段：
-- 网络往返 + 服务端排队（到响应头），以及模型真正开始吐字（头到尾）。
-- 只有把前一段单独记下来，相减才知道「慢是慢在网络，还是慢在模型」。
-- 缺了它，用量面板只能给出一个总的首 token 耗时，用户无法判断该换网络还是换模型。
ALTER TABLE llm_call_records ADD COLUMN headersMillis INTEGER;
