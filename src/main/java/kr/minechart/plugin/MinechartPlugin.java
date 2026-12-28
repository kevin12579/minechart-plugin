package kr.minechart.plugin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 마인차트 플러그인 v1.
 *
 * <ul>
 *   <li>1분마다 마인차트에 신호를 보낸다: 동접 · 버전 · 그 사이의 접속/퇴장 · 처리한 추천 번호.
 *   <li>보티파이어로 온 마인차트 추천에 {@code rewards.yml} 의 보상을 준다. 접속해 있지 않으면 보관했다가 접속할 때 준다.
 *   <li>신호의 응답으로 "아직 확인 안 된 추천"을 받는다. 보티파이어로 이미 받은 것이면 번호만 맞춰 확인하고, 보티파이어가
 *       놓친 것(overdue)이면 여기서 보상한 뒤 확인한다 — 그래서 보티파이어가 잠깐 막혀도 보상이 빠지지 않는다.
 * </ul>
 *
 * <p>상태는 전부 서버 메인 스레드에서만 만진다. HTTP 만 비동기로 나갔다가 결과를 들고 메인 스레드로 돌아온다. 그래서
 * 잠금이 없다.
 */
public final class MinechartPlugin extends JavaPlugin implements Listener {

    private static final String SERVICE = "minechart.kr";
    private static final long HEARTBEAT_TICKS = 20L * 60;
    private static final long RECEIVED_TTL_MILLIS = 48L * 3600 * 1000;
    private static final int HANDLED_MAX = 1000;
    /** 마인차트가 신호 하나에서 받는 접속 · 퇴장 이벤트 수(서버 쪽 한도와 같다). */
    private static final int MAX_EVENTS_PER_BEAT = 500;
    private static final int MAX_EVENTS_QUEUED = 5000;
    private static final int MAX_ONLINE_LIST = 2000;
    private static final String NO_KEY = "연결 안 됨 · config.yml 의 api-key 가 비어 있어요";

    // ── data.yml 에 남는 것 (서버가 꺼져도 잃으면 안 되는 것) ──
    /** 접속하면 줄 보상 횟수. 키는 소문자 닉네임. */
    private final Map<String, Integer> held = new HashMap<String, Integer>();
    /** 보티파이어로 받아 보상까지 했지만 아직 추천 번호를 못 맞춘 것. "소문자닉네임|받은시각". */
    private final List<String> received = new ArrayList<String>();
    /** 처리를 끝낸 추천 번호. 같은 추천에 보상을 두 번 주지 않으려고 둔다. */
    private final Set<Long> handled = new LinkedHashSet<Long>();

    // ── 다음 신호에 실어 보낼 것 ──
    private final List<JsonObject> events = new ArrayList<JsonObject>();
    private final Set<Long> confirms = new LinkedHashSet<Long>();
    /** 이벤트를 낸 후원. 마인차트가 확인 응답을 받을 때까지 보낸다 */
    private final Set<String> donationAcks = new LinkedHashSet<String>();
    private final Set<String> firedDonations = new LinkedHashSet<String>();
    private final Set<String> refundAcks = new LinkedHashSet<String>();

    /** null 이면 아직 한 번도 제대로 읽지 못했다 — 그동안은 보상도, 추천 처리도 미룬다. */
    private YamlConfiguration rewards;
    private boolean sending;
    private String lastProblem = "";
    private String status = "아직 신호를 보내지 않았어요";

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "rewards.yml").exists()) {
            saveResource("rewards.yml", false);
        }
        boolean settings = loadSettings();
        loadData();
        getServer().getPluginManager().registerEvents(this, this);
        listenToVotifier();
        // /reload 로 켜졌을 때 이미 들어와 있는 사람들
        for (Player player : Bukkit.getOnlinePlayers()) {
            queue("JOIN", player);
        }
        if (settings && getConfig().getString("api-key", "").isEmpty()) {
            status = NO_KEY;
            getLogger().warning("api-key 가 비어 있어요. 마인차트 대시보드 › 플러그인 연동에서 받은 키를 config.yml 에 넣고 /minechart reload 하세요.");
        }
        Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                heartbeat();
            }
        }, 40L, HEARTBEAT_TICKS);
    }

    @Override
    public void onDisable() {
        // 꺼지는 중에는 스케줄러를 쓸 수 없다. 마지막 신호는 그 자리에서 보내고 기다린다(최대 3초)
        for (Player player : Bukkit.getOnlinePlayers()) {
            queue("QUIT", player);
        }
        String key = getConfig().getString("api-key", "");
        if (!key.isEmpty()) {
            try {
                post(key, payload(true).toString(), 3000);
            } catch (IOException | RuntimeException ignored) {
                // 못 보내도 괜찮다 — 마인차트가 신호가 끊긴 것을 보고 접속 기록을 닫는다
            }
        }
        saveData();
    }

    // ── 신호 ─────────────────────────────────────────────────

    private void heartbeat() {
        final String key = getConfig().getString("api-key", "");
        if (key.isEmpty() || sending) {
            return;
        }
        final String body = payload(false).toString();
        final int sentEvents = Math.min(events.size(), MAX_EVENTS_PER_BEAT);
        final List<Long> sentConfirms = new ArrayList<Long>(confirms);
        final List<String> sentAcks = new ArrayList<String>(donationAcks);
        final List<String> sentRefundAcks = new ArrayList<String>(refundAcks);
        sending = true;
        Bukkit.getScheduler().runTaskAsynchronously(this, new Runnable() {
            @Override
            public void run() {
                String response = null;
                String problem = null;
                try {
                    response = post(key, body, 5000);
                } catch (IOException | RuntimeException e) {
                    // RuntimeException: api-url 의 포트가 틀린 것 등. 놓치면 sending 이 켜진 채 남아 신호가 영영 멈춘다
                    problem = String.valueOf(e.getMessage());
                }
                final String ok = response;
                final String failed = problem;
                if (!isEnabled()) {
                    return;
                }
                Bukkit.getScheduler().runTask(MinechartPlugin.this, new Runnable() {
                    @Override
                    public void run() {
                        sending = false;
                        if (ok == null) {
                            problem(failed);
                            return;
                        }
                        // 마인차트가 받았다. 보낸 만큼만 지운다 — 보내는 사이에 쌓인 것은 다음 번에 간다
                        events.subList(0, Math.min(sentEvents, events.size())).clear();
                        confirms.removeAll(sentConfirms);
                        donationAcks.removeAll(sentAcks);
                        refundAcks.removeAll(sentRefundAcks);
                        answer(ok);
                    }
                });
            }
        });
    }

    private JsonObject payload(boolean shuttingDown) {
        JsonObject json = new JsonObject();
        json.addProperty("pluginVersion", getDescription().getVersion());
        json.addProperty("serverVersion", Bukkit.getName() + " " + Bukkit.getBukkitVersion());
        json.addProperty("onlinePlayers", shuttingDown ? 0 : Bukkit.getOnlinePlayers().size());
        json.addProperty("maxPlayers", Bukkit.getMaxPlayers());
        // 마인차트는 접속자 목록으로 "지금 없는 사람의 열린 기록"을 닫는다. 목록이 2,000명을 넘거나, 밀린 이벤트를
        // 나눠 보내는 중이면(옛 접속 이벤트가 지금 시각으로 닫혀 플레이 시간이 부풀려진다) 목록을 빼고 보낸다
        if (shuttingDown
                || (Bukkit.getOnlinePlayers().size() <= MAX_ONLINE_LIST && events.size() <= MAX_EVENTS_PER_BEAT)) {
            JsonArray online = new JsonArray();
            if (!shuttingDown) {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    online.add(player.getUniqueId().toString());
                }
            }
            json.add("online", online);
        }
        // 한 번에 500건까지만 받는다. 오래 끊겨 쌓인 것은 다음 신호들에 나눠 보낸다 — 한꺼번에 보내면 계속 거절당한다
        JsonArray queued = new JsonArray();
        for (JsonObject event : events.subList(0, Math.min(events.size(), MAX_EVENTS_PER_BEAT))) {
            queued.add(event);
        }
        json.add("events", queued);
        JsonArray ids = new JsonArray();
        for (Long id : confirms) {
            ids.add(id);
        }
        json.add("confirms", ids);
        JsonArray acks = new JsonArray();
        for (String id : donationAcks) {
            acks.add(id);
        }
        json.add("donationAcks", acks);
        JsonArray refunds = new JsonArray();
        for (String id : refundAcks) {
            refunds.add(id);
        }
        json.add("refundAcks", refunds);
        JsonObject features = new JsonObject();
        features.addProperty("voteRewards", rewardsEnabled());
        json.add("features", features);
        return json;
    }

    /** 신호의 응답: 아직 확인 안 된 추천 목록. */
    private void answer(String response) {
        JsonObject data = new JsonParser().parse(response).getAsJsonObject().getAsJsonObject("data");
        String serverName = data.get("serverName").getAsString();
        if (!lastProblem.isEmpty() || status.startsWith("아직")) {
            getLogger().info("마인차트에 연결됐어요: " + serverName);
        }
        lastProblem = "";
        status = "연결됨 · " + serverName;

        boolean changed = false;
        List<Player> winners = new ArrayList<Player>();
        for (JsonElement element : data.getAsJsonArray("votes")) {
            JsonObject vote = element.getAsJsonObject();
            long id = vote.get("id").getAsLong();
            String nickname = vote.get("nickname").getAsString();
            if (handled.contains(id)) {
                confirms.add(id); // 지난 확인이 마인차트에 닿지 않았다. 다시 알린다
            } else if (takeReceived(nickname)) {
                done(id); // 보티파이어로 이미 받아 보상한 추천
                changed = true;
            } else if (vote.get("overdue").getAsBoolean() && rewardsEnabled()) {
                getLogger().info(nickname + " 님의 추천이 보티파이어로 오지 않아 마인차트에서 직접 받았어요.");
                done(id);
                changed = true;
                Player player = hold(nickname);
                if (player != null) {
                    winners.add(player);
                }
            }
        }
        // 주기 전에 한 번에 적는다 — 주다가 멈춰도 다음 신호에 또 주지 않고, 추천이 밀려 와도 파일은 한 번만 쓴다
        if (changed) {
            saveData();
        }
        for (Player player : winners) {
            give(player);
        }
        if (data.has("preregJoins")) {
            for (JsonElement element : data.getAsJsonArray("preregJoins")) {
                JsonObject join = element.getAsJsonObject();
                Bukkit.getPluginManager().callEvent(new MinechartPreregJoinEvent(
                        java.util.UUID.fromString(join.get("uuid").getAsString()), join.get("name").getAsString()));
            }
        }
        if (data.has("donations")) {
            for (JsonElement element : data.getAsJsonArray("donations")) {
                donation(element.getAsJsonObject());
            }
        }
        if (data.has("refunds")) {
            for (JsonElement element : data.getAsJsonArray("refunds")) {
                refund(element.getAsJsonObject());
            }
        }
    }

    /** 환불 1건. 접속 여부와 상관없이 바로 이벤트를 낸다(회수는 오프라인이어도 해야 한다). */
    private void refund(JsonObject d) {
        String id = d.get("donation_id").getAsString();
        refundAcks.add(id);
        if (!firedDonations.add("refund:" + id)) {
            return; // 지난 확인 응답이 닿지 않았다
        }
        saveData(); // 확인 응답이 닿기 전에 서버가 꺼져도 같은 환불 이벤트를 두 번 내지 않는다
        JsonObject p = d.getAsJsonObject("player");
        java.util.UUID uuid = p.has("uuid") && !p.get("uuid").isJsonNull() ? java.util.UUID.fromString(p.get("uuid").getAsString()) : null;
        String name = p.get("name").getAsString();
        Player player = uuid != null ? Bukkit.getPlayer(uuid) : null;
        if (player == null) {
            player = Bukkit.getPlayerExact(name);
        }
        Bukkit.getPluginManager().callEvent(new MinechartRefundEvent(java.util.UUID.fromString(id), player, name, uuid, d.get("amount").getAsInt()));
    }

    /**
     * 후원 1건. 후원자가 접속해 있으면 이벤트를 내고 확인 응답을 보낸다. 아니면 그냥 둔다 — 마인차트가 확인 응답을 받을 때까지
     * 다음 신호마다 다시 보내 준다(접속하면 그때 난다).
     *
     * <p>ponytail: 베드락(Floodgate) 접두사 이름은 UUID 가 없으면 이름으로만 맞춘다. 문제가 되면 xuid 로 찾는다.
     */
    private void donation(JsonObject d) {
        String id = d.get("donation_id").getAsString();
        if (firedDonations.contains(id)) {
            donationAcks.add(id); // 지난 확인 응답이 닿지 않았다
            return;
        }
        JsonObject p = d.getAsJsonObject("player");
        Player player = null;
        if (p.has("uuid") && !p.get("uuid").isJsonNull()) {
            player = Bukkit.getPlayer(java.util.UUID.fromString(p.get("uuid").getAsString()));
        }
        if (player == null) {
            player = Bukkit.getPlayerExact(p.get("name").getAsString());
        }
        if (player == null) {
            return;
        }
        Bukkit.getPluginManager().callEvent(new MinechartDonationEvent(java.util.UUID.fromString(id), player,
                d.get("amount").getAsInt(), d.get("method").getAsString(),
                d.get("paid_at").isJsonNull() ? "" : d.get("paid_at").getAsString()));
        firedDonations.add(id);
        donationAcks.add(id);
        Iterator<String> oldest = firedDonations.iterator();
        while (firedDonations.size() > HANDLED_MAX) {
            oldest.next();
            oldest.remove();
        }
        saveData(); // 확인 응답이 닿기 전에 서버가 꺼져도 같은 후원 보상을 두 번 주지 않는다
    }

    private void done(long id) {
        handled.add(id);
        confirms.add(id);
        Iterator<Long> oldest = handled.iterator();
        while (handled.size() > HANDLED_MAX) {
            oldest.next();
            oldest.remove();
        }
    }

    /** 같은 말을 1분마다 찍지 않는다. 사유가 바뀔 때만. */
    private void problem(String message) {
        status = "연결 안 됨 · " + message;
        if (!message.equals(lastProblem)) {
            getLogger().warning("마인차트에 신호를 보내지 못했어요: " + message);
            lastProblem = message;
        }
    }

    private String post(String key, String body, int timeoutMillis) throws IOException {
        String base = getConfig().getString("api-url", "https://minechart.kr");
        HttpURLConnection http = (HttpURLConnection) new URL(base + "/v1/plugin/heartbeat").openConnection();
        try {
            http.setConnectTimeout(timeoutMillis);
            http.setReadTimeout(timeoutMillis);
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            http.setRequestProperty("X-Api-Key", key);
            http.setRequestProperty("User-Agent", "Minechart-Plugin/" + getDescription().getVersion());
            OutputStream out = http.getOutputStream();
            try {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            int code = http.getResponseCode();
            InputStream in = code < 400 ? http.getInputStream() : http.getErrorStream();
            String text = in == null ? "" : read(in);
            if (code == 200) {
                return text;
            }
            // 마인차트가 사유를 한국어로 돌려준다(키가 틀림 · 대시보드에서 꺼져 있음 …)
            String reason = "HTTP " + code;
            try {
                reason = new JsonParser().parse(text).getAsJsonObject().getAsJsonObject("error").get("message").getAsString();
            } catch (RuntimeException ignored) {
                // 마인차트가 아닌 것(프록시 · 방화벽)이 답했다
            }
            throw new IOException(reason);
        } finally {
            http.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    // ── 접속 · 퇴장 ──────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        queue("JOIN", player);
        if (held.containsKey(player.getName().toLowerCase(Locale.ROOT))) {
            // 들어오자마자 주면 인벤토리 · 채팅이 아직 준비가 안 된 서버가 있다
            Bukkit.getScheduler().runTaskLater(this, new Runnable() {
                @Override
                public void run() {
                    giveHeld(player);
                }
            }, 40L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        queue("QUIT", event.getPlayer());
    }

    private void queue(String type, Player player) {
        JsonObject event = new JsonObject();
        event.addProperty("type", type);
        event.addProperty("uuid", player.getUniqueId().toString());
        event.addProperty("name", player.getName());
        event.addProperty("at", System.currentTimeMillis());
        events.add(event);
        // 마인차트에 오래 닿지 못하면 끝없이 쌓인다. 가장 오래된 것부터 버린다
        if (events.size() > MAX_EVENTS_QUEUED) {
            events.remove(0);
        }
    }

    // ── 추천 보상 ────────────────────────────────────────────

    /**
     * 보티파이어 이벤트를 리플렉션으로 듣는다. 컴파일 의존이 없어 NuVotifier · VotifierPlus 어느 쪽이든 되고, 보티파이어가
     * 없어도 플러그인이 켜진다(그때는 접속 통계만 보낸다).
     */
    private void listenToVotifier() {
        final Class<? extends Event> eventClass;
        try {
            eventClass = Class.forName("com.vexsoftware.votifier.model.VotifierEvent").asSubclass(Event.class);
        } catch (ClassNotFoundException e) {
            getLogger().warning("보티파이어(NuVotifier 또는 VotifierPlus)가 없어요. 추천을 받으려면 먼저 설치하세요.");
            return;
        }
        getServer().getPluginManager().registerEvent(eventClass, this, EventPriority.NORMAL, new EventExecutor() {
            @Override
            public void execute(Listener listener, Event event) {
                if (!eventClass.isInstance(event)) {
                    return;
                }
                try {
                    Object vote = eventClass.getMethod("getVote").invoke(event);
                    Method service = vote.getClass().getMethod("getServiceName");
                    Method username = vote.getClass().getMethod("getUsername");
                    final String from = String.valueOf(service.invoke(vote));
                    final String name = String.valueOf(username.invoke(vote));
                    if (Bukkit.isPrimaryThread()) {
                        onVote(from, name);
                    } else {
                        Bukkit.getScheduler().runTask(MinechartPlugin.this, new Runnable() {
                            @Override
                            public void run() {
                                onVote(from, name);
                            }
                        });
                    }
                } catch (ReflectiveOperationException e) {
                    getLogger().warning("보티파이어 투표를 읽지 못했어요: " + e);
                }
            }
        }, this);
    }

    private void onVote(String service, String username) {
        // 다른 추천 사이트의 투표는 그 사이트를 맡은 플러그인의 일이다
        if (!SERVICE.equalsIgnoreCase(service) || username.isEmpty()) {
            return;
        }
        // api-key 없이 보상만 쓰는 서버는 마인차트의 응답이 없어 여기서 옛것을 지운다(시각순으로 쌓인다)
        long now = System.currentTimeMillis();
        while (!received.isEmpty() && receivedAt(received.get(0)) < now - RECEIVED_TTL_MILLIS) {
            received.remove(0);
        }
        // 보상을 다른 플러그인이 주더라도 받았다는 것은 마인차트에 알린다
        received.add(username.toLowerCase(Locale.ROOT) + "|" + now);
        Player player = rewardsEnabled() ? hold(username) : null;
        saveData(); // 주기 전에 적는다 — 주다가 멈춰도 두 번 주지 않는다
        if (player != null) {
            give(player);
        }
    }

    private boolean takeReceived(String nickname) {
        String prefix = nickname.toLowerCase(Locale.ROOT) + "|";
        long expired = System.currentTimeMillis() - RECEIVED_TTL_MILLIS;
        boolean found = false;
        for (Iterator<String> it = received.iterator(); it.hasNext(); ) {
            String entry = it.next();
            if (receivedAt(entry) < expired) {
                it.remove();
            } else if (!found && entry.startsWith(prefix)) {
                it.remove();
                found = true;
            }
        }
        return found;
    }

    private static long receivedAt(String entry) {
        return Long.parseLong(entry.substring(entry.lastIndexOf('|') + 1));
    }

    /**
     * 추천 하나의 보상을 누구에게 줄지 정한다. 저장은 부른 쪽이 한다.
     *
     * @return 지금 줄 수 있는 사람. 접속해 있지 않거나 rewards.yml 을 아직 읽지 못했으면 보관하고 null
     */
    private Player hold(String username) {
        Player player = Bukkit.getPlayerExact(username);
        if (player != null && rewards != null) {
            return player;
        }
        String key = username.toLowerCase(Locale.ROOT);
        Integer count = held.get(key);
        held.put(key, count == null ? 1 : count + 1);
        return null;
    }

    private void giveHeld(Player player) {
        if (!player.isOnline() || rewards == null) {
            return;
        }
        Integer count = held.remove(player.getName().toLowerCase(Locale.ROOT));
        if (count == null) {
            return;
        }
        saveData(); // 주기 전에 지운다 — 주다가 서버가 죽어도 두 번 주지 않는다
        for (int i = 0; i < count; i++) {
            give(player);
        }
    }

    private void give(Player player) {
        for (String command : rewards.getStringList("commands")) {
            if (command.trim().isEmpty()) {
                continue;
            }
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("{player}", player.getName()));
            } catch (RuntimeException e) {
                // 명령어 하나가 오류를 내도 나머지 보상은 준다
                getLogger().log(java.util.logging.Level.WARNING, "보상 명령어가 오류를 냈어요. rewards.yml 을 확인하세요: " + command, e);
            }
        }
        for (Map<?, ?> item : rewards.getMapList("items")) {
            Material material = Material.matchMaterial(String.valueOf(item.get("material")));
            if (material == null) {
                getLogger().warning("rewards.yml 의 아이템 이름을 확인하세요: " + item.get("material"));
                continue;
            }
            int amount = item.get("amount") instanceof Number ? ((Number) item.get("amount")).intValue() : 1;
            for (ItemStack left : player.getInventory().addItem(new ItemStack(material, Math.max(amount, 1))).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), left);
            }
        }
        String message = rewards.getString("message", "");
        if (!message.isEmpty()) {
            player.sendMessage(color(message.replace("{player}", player.getName())));
        }
        String broadcast = rewards.getString("broadcast", "");
        if (!broadcast.isEmpty()) {
            Bukkit.broadcastMessage(color(broadcast.replace("{player}", player.getName())));
        }
    }

    private boolean rewardsEnabled() {
        return getConfig().getBoolean("vote-rewards.enabled", true);
    }

    private static String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    // ── 설정 · 저장 ──────────────────────────────────────────

    /**
     * config.yml · rewards.yml 을 읽는다. 문법이 틀리면 지금 쓰던 설정을 그대로 둔다 — {@code loadConfiguration} 은 틀린 파일을
     * 빈 설정으로 읽어서, 추천을 보상 없이 '지급 완료'로 넘기거나 키가 사라져 신호가 끊긴다.
     *
     * @return 다 읽었으면 true
     */
    private boolean loadSettings() {
        // 처음 켤 때 config.yml 이 깨져 있으면 vote-rewards.enabled 도 모른다. 보상은 고칠 때까지 보관한다
        try {
            new YamlConfiguration().load(new File(getDataFolder(), "config.yml"));
            reloadConfig();
        } catch (IOException | InvalidConfigurationException e) {
            return broken("config.yml — " + e.getMessage());
        }
        try {
            YamlConfiguration loaded = new YamlConfiguration();
            loaded.load(new File(getDataFolder(), "rewards.yml"));
            rewards = loaded;
        } catch (IOException | InvalidConfigurationException e) {
            return broken("rewards.yml — " + e.getMessage());
        }
        return true;
    }

    private boolean broken(String reason) {
        getLogger().severe("설정 파일을 읽지 못했어요. 따옴표와 들여쓰기를 확인하고 /minechart reload 하세요.\n" + reason);
        if (rewards == null) {
            status = "연결 안 됨 · 설정 파일을 읽지 못했어요(콘솔 확인)";
        }
        return false;
    }

    private void loadData() {
        File file = new File(getDataFolder(), "data.yml");
        YamlConfiguration data = new YamlConfiguration();
        data.options().pathSeparator('/'); // saveData 와 같은 구분자
        if (file.exists()) {
            try {
                data.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                getLogger().severe("data.yml 을 읽지 못했어요. 보관 중인 보상을 불러오지 못했어요: " + e.getMessage());
            }
        }
        if (data.isConfigurationSection("held")) {
            for (String name : data.getConfigurationSection("held").getKeys(false)) {
                held.put(name, data.getInt("held/" + name));
            }
        }
        received.addAll(data.getStringList("received"));
        handled.addAll(data.getLongList("handled"));
        firedDonations.addAll(data.getStringList("fired"));
        // 확인이 마인차트에 닿았는지는 모른다. 닿지 않았다면 다음 응답에 그 추천이 다시 오고, 그때 다시 알린다
    }

    private void saveData() {
        YamlConfiguration data = new YamlConfiguration();
        // 닉네임에 점이 들어갈 수 있다(베드락 .Steve). 점을 경로 구분자로 읽지 않게 구분자를 바꾼다
        data.options().pathSeparator('/');
        for (Map.Entry<String, Integer> entry : held.entrySet()) {
            data.set("held/" + entry.getKey(), entry.getValue());
        }
        data.set("received", received);
        data.set("handled", new ArrayList<Long>(handled));
        data.set("fired", new ArrayList<String>(firedDonations));
        try {
            data.save(new File(getDataFolder(), "data.yml"));
        } catch (IOException e) {
            getLogger().severe("data.yml 을 저장하지 못했어요. 보관 중인 보상이 재시작 때 사라질 수 있어요: " + e.getMessage());
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!loadSettings()) {
                sender.sendMessage("[마인차트] 설정 파일을 읽지 못했어요. 이전 설정을 그대로 써요. 따옴표와 들여쓰기를 확인하세요(자세한 내용은 콘솔).");
                return true;
            }
            for (Player player : Bukkit.getOnlinePlayers()) {
                giveHeld(player); // 설정을 못 읽는 동안 보관한 보상
            }
            sender.sendMessage("[마인차트] 설정을 다시 읽었어요.");
            if (getConfig().getString("api-key", "").isEmpty()) {
                status = NO_KEY;
            }
            heartbeat();
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("[마인차트] " + status);
            sender.sendMessage("[마인차트] 추천 보상: " + (rewardsEnabled() ? "켜짐" : "꺼짐") + " · 보관 중인 보상: " + held.size() + "명");
            return true;
        }
        return false;
    }
}
