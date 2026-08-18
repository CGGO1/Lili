package com.lili.rag.chat.mapper;

import com.lili.rag.chat.model.entity.ChatRoom;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 聊天室 Mapper。
 */
@Mapper
public interface ChatRoomMapper extends BaseMapper<ChatRoom> {
}
