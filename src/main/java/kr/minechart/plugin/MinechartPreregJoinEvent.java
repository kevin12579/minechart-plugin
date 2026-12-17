package kr.minechart.plugin;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * 마인차트에서 사전예약한 사람이 정식 오픈 뒤 처음 접속했다. 신청자마다 한 번만 난다.
 * 사전예약 보상은 이 이벤트를 받아 서버 플러그인에서 지급한다. 접속 뒤 다음 연결 확인(최대 1분) 때 메인 스레드에서 난다.
 */
public final class MinechartPreregJoinEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID uuid;
    private final String name;

    MinechartPreregJoinEvent(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public UUID getUniqueId() {
        return uuid;
    }

    /** 서버에 보이는 이름(베드락은 접두사 포함). */
    public String getName() {
        return name;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
