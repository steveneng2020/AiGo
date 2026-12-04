-- 70: 用户插话标记
--
-- AI 运行中用户补充的要求（插话）落库时打上这个标记，
-- 聊天气泡据此加「用户中途插话」标识与普通对话区分，
-- 否则事后回看分不清哪句是正常提问、哪句是打断运行塞进去的。
ALTER TABLE agent_messages ADD COLUMN isUserInterjection INTEGER NOT NULL DEFAULT 0;
