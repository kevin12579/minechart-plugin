# 마인차트 플러그인 (Spigot · Paper · Purpur)

[마인차트](https://minechart.kr)에 등록한 마인크래프트 서버를 위한 공식 플러그인.
접속 통계와 추천 전달 확인을 마인차트로 보내고, 마인차트 추천에 보상을 준다.

- Spigot · Paper · Purpur **1.13 이상** (Java 8 이상)
- 추천은 **보티파이어**로 받는다. NuVotifier 또는 VotifierPlus 가 먼저 있어야 한다
- 마인차트와는 HTTP 로만 말한다

> **Velocity 로 여러 서버를 묶은 네트워크**라면 이 플러그인 대신
> [minechart-velocity](https://github.com/kevin12579/minechart-velocity) 를 프록시에 넣는다. 네트워크 전체의 접속이
> 한 번에 잡힌다(백엔드 서버 하나에 넣으면 그 서버에 있던 시간만 잡힌다). **둘 중 하나만** 쓴다 — 같은 키로 둘 다
> 넣으면 접속 기록이 겹친다.

## 하는 일

| 기능 | 내용 | 끄는 곳 |
|---|---|---|
| 접속 · 퇴장 기록 | 플레이 시간 통계와 리뷰 자격(그 서버 누적 플레이 3시간)의 원본 | 끌 수 없음 |
| 신호 | 1분마다 동접 · 버전을 보낸다. 끊기면 대시보드에 '연결 끊김'으로 보인다 | — |
| 추천 전달 확인 | 보티파이어로 받은 마인차트 추천을 마인차트에 알려 '전달됨'으로 바꾼다 | — |
| 추천 보상 | `rewards.yml` 의 보상(명령어 · 아이템)을 준다. 접속해 있지 않으면 보관했다가 접속할 때 준다. 보티파이어가 놓친 추천은 마인차트에서 직접 받아 보상한다 | `config.yml` `vote-rewards.enabled` |
| 후원 · 환불 · 사전예약 이벤트 | 다른 플러그인이 받아 쓸 수 있게 Bukkit 이벤트를 낸다(`MinechartDonationEvent` · `MinechartRefundEvent` · `MinechartPreregJoinEvent`) | — |

## 마인차트로 보내는 데이터

1분마다 `POST {api-url}/v1/plugin/heartbeat` 한 번. 헤더 `X-Api-Key` 에 대시보드에서 받은 키를 싣는다. **키가 비어 있으면
아무것도 보내지 않는다.**

| 항목 | 내용 | 쓰는 곳 |
|---|---|---|
| 플러그인 · 서버 버전 | 예: `1.0.0`, `Paper 1.21.4-R0.1-SNAPSHOT` | 대시보드 › 플러그인 연동 |
| 동접 · 최대 인원 | 숫자 두 개 | 연결 기록 · 플러그인 통계 |
| 지금 접속자 | 접속 중인 플레이어의 UUID 목록 | 서버가 꺼졌다 켜져 퇴장이 빠진 기록을 닫는다 |
| 접속 · 퇴장 이벤트 | 플레이어 UUID · 닉네임 · 시각 | 플레이 시간 통계 · 리뷰 자격 |
| 처리한 추천 · 후원 · 환불 번호 | 마인차트가 준 번호 | 전달 확인 |
| 설정 상태 | 추천 보상을 켰는지 | 대시보드에 표시 |

**보내지 않는 것**: IP 주소, 채팅, 명령어, 인벤토리, 월드 데이터, 다른 플러그인 정보.

응답으로는 서버 이름, 아직 확인 안 된 추천(번호 · 닉네임), 후원 · 환불 · 사전예약 알림을 받는다.

## 설치

1. 보티파이어를 먼저 설치하고, 마인차트 대시보드 › 플러그인 연동 › 보티파이어에 주소 · 포트 · 토큰을 넣는다
2. `Minechart-x.y.z.jar` 를 `plugins` 폴더에 넣고 서버를 한 번 켠다
3. `plugins/Minechart/config.yml` 의 `api-key` 에 대시보드에서 받은 키를 넣는다
4. 보상은 `plugins/Minechart/rewards.yml` 에서 정한다
5. VotingPlugin 같은 보상 플러그인을 이미 쓰고 있다면 **한쪽만** 켠다 — 둘 다 켜면 보상이 두 번 나간다. 마인차트 보상을 끄려면 `vote-rewards.enabled: false`
6. `/minechart reload` → 콘솔에 `마인차트에 연결됐어요` 가 보이면 끝

## 명령어

| 명령어 | 내용 |
|---|---|
| `/minechart status` | 연결 상태 · 보관 중인 보상 |
| `/minechart reload` | `config.yml` · `rewards.yml` 다시 읽고 바로 신호 보내기 |

권한: `minechart.admin` (기본 OP)

## 파일

- `config.yml` — 키 · 추천 보상 켜고 끄기
- `rewards.yml` — 추천 보상
- `data.yml` — 보관 중인 보상과 처리한 추천 번호. **지우지 말 것**(지우면 보관 중인 보상이 사라진다)

## 빌드

```
./gradlew build      # build/libs/Minechart-<버전>.jar
```

## 라이선스

MIT
