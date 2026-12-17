package kr.minechart.plugin;

import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * 마인차트에서 후원이 환불됐다. 지급한 리워드의 회수는 이 이벤트를 받아 서버 플러그인 · 스크립트에서 한다.
 *
 * <p>{@link MinechartDonationEvent} 가 났던 후원에만 난다. 후원 이벤트와 달리 <b>후원자가 접속해 있지 않아도 바로 난다</b> —
 * 그때 {@link #getPlayer()} 는 null 이니 {@link #getPlayerName()} · {@link #getPlayerUuid()} 로 처리한다. 후원마다 한 번,
 * 메인 스레드에서 난다.
 */
public final class MinechartRefundEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID donationId;
    private final Player player;
    private final String playerName;
    private final UUID playerUuid;
    private final int amount;

    MinechartRefundEvent(UUID donationId, Player player, String playerName, UUID playerUuid, int amount) {
        this.donationId = donationId;
        this.player = player;
        this.playerName = playerName;
        this.playerUuid = playerUuid;
        this.amount = amount;
    }

    public UUID getDonationId() {
        return donationId;
    }

    /** 접속 중이면 그 플레이어, 아니면 null. */
    public Player getPlayer() {
        return player;
    }

    /** 후원할 때의 닉네임. */
    public String getPlayerName() {
        return playerName;
    }

    /** 마인차트에 연동된 계정의 UUID. 연동하지 않은 후원자면 null. */
    public UUID getPlayerUuid() {
        return playerUuid;
    }

    /** 환불된 금액(원). */
    public int getAmount() {
        return amount;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
