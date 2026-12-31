package dev.yucktheslime.tradeofimmersion.client.fixture;

import dev.architectury.event.events.client.ClientTickEvent;
import dev.architectury.networking.NetworkManager;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.client.dialogue.DialogueClient;
import dev.yucktheslime.tradeofimmersion.client.voice.VoiceClient;
import dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.entity.Entity;

/** CI-only client driver; not part of any delivered playtest. */
public final class ToiClientFixture {
    private static int stage, fallbackCount;
    private static long changed, joined;
    private static boolean finished, connectAttempted;
    private ToiClientFixture(){}
    public static void init(){if(Boolean.getBoolean("toi.clientFixture")) ClientTickEvent.CLIENT_POST.register(ToiClientFixture::tick);}
    public static void noteFallback(String text){if(Boolean.getBoolean("toi.clientFixture")&&text.contains("Fixture fallback response"))fallbackCount++;}
    private static void next(int n){stage=n;changed=System.currentTimeMillis();}
    private static boolean has(String text){return DialogueClient.history().stream().anyMatch(e->e.text().contains(text));}
    private static void mark(String text){TradeOfImmersion.LOGGER.info("TOI_CLIENT_FIXTURE {}",text);}
    private static void send(Entity target,String text){NetworkManager.sendToServer(new DialogueNet.Talk(target.getId(),text,false));}
    private static void tick(Minecraft mc){
        if(finished)return;
        // Quick Play was ignored by the headless development launcher. Use the
        // normal vanilla connect screen on the actual title screen instead.
        if(mc.player==null||mc.level==null||mc.getConnection()==null){
            if(!connectAttempted && mc.screen instanceof TitleScreen title){
                connectAttempted=true;
                mark("CONNECT_LOOPBACK");
                String address="127.0.0.1:25565";
                ConnectScreen.startConnecting(title,mc,ServerAddress.parseString(address),
                        new ServerData("TOI local fixture",address,ServerData.Type.OTHER),false,null);
            }
            return;
        }
        long now=System.currentTimeMillis();
        if(joined==0){joined=now;changed=now;}
        Entity target=null;
        for(Entity e:mc.level.entitiesForRendering())if(e instanceof VillagerEntityMCA&&e.isAlive()&&e.distanceToSqr(mc.player)<100){target=e;break;}
        if(now-changed>90000){mark("FAIL timeout stage "+stage);finished=true;return;}
        if(target==null||now-joined<3000)return;
        if(stage==0){
            send(target,"password is fixture-direct-never-send");next(1);
        }else if(stage==1&&has("This line was not sent to NPCs or AI")){
            mark("PASS_DIRECT_SECRET_BLOCK");mc.getConnection().sendChat("password is fixture-public-never-send");next(2);
        }else if(stage==2&&has("TOI blocked this chat message")){
            mark("PASS_PUBLIC_SECRET_BLOCK");send(target,"Fixture normal question");next(3);
        }else if(stage==3&&has("Fixture normal response")&&VoiceClient.status().startsWith("voiced ")){
            mark("PASS_NORMAL_DIALOGUE_AND_CLIENT_WAV");next(4);
        }else if(stage==4&&now-changed>3000){
            send(target,"Fixture fallback question");next(5);
        }else if(stage==5&&has("Fixture fallback response")&&fallbackCount==1){
            mark("PASS_NATIVE_FALLBACK_ONCE");next(6);
        }else if(stage==6&&now-changed>5000){
            if(fallbackCount!=1){mark("FAIL late fallback duplicate");finished=true;return;}
            mark("PASS_ALL");finished=true;
        }
    }
}
