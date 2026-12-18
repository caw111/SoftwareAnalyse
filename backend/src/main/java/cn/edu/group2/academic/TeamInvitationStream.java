package cn.edu.group2.academic;

import java.io.IOException;
import java.util.*;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A wake-up signal for the current API instance. Details always require a fresh authenticated read. */
@Component
class TeamInvitationStream {
    private final Map<SseEmitter,String> connections=new LinkedHashMap<>();
    // Leave capacity for ordinary requests and for reconnects during navigation.
    private static final int MAX_STREAMS=128;
    private static final int MAX_PER_USER=8;

    SseEmitter subscribe(String user) throws IOException {
        var stream=new SseEmitter(300_000L);
        stream.onCompletion(()->remove(stream));
        stream.onError(error->remove(stream));
        stream.onTimeout(stream::complete);
        SseEmitter oldest=null;
        synchronized(connections) {
            var existing=connections.entrySet().stream().filter(e->user.equals(e.getValue())).toList();
            if(existing.size()>=MAX_PER_USER){
                oldest=existing.getFirst().getKey();
                connections.remove(oldest);
            }
            if(connections.size()>=MAX_STREAMS)
                throw new ApiException(503,"BUSY","通知连接繁忙，请稍后重试");
            connections.put(stream,user);
        }
        if(oldest!=null)oldest.complete();
        // Register before requesting the initial snapshot, closing the connect/read gap.
        try {stream.send(SseEmitter.event().data("ready"));}
        catch(IOException | RuntimeException error){remove(stream);throw error;}
        return stream;
    }

    private void remove(SseEmitter stream) {
        synchronized(connections){connections.remove(stream);}
    }

    @TransactionalEventListener
    void changed(CollaborationService.InvitationsChanged event){
        send(event.recipients(),false);
    }

    @Scheduled(fixedRate=15_000)
    void keepAlive(){send(Set.of(),true);}

    private void send(Set<String> recipients,boolean heartbeat) {
        List<SseEmitter> targets;
        synchronized(connections) {
            targets=connections.entrySet().stream()
                .filter(e->heartbeat || recipients.contains(e.getValue()))
                .map(Map.Entry::getKey).toList();
        }
        // A slow socket must never delay the invitation transaction or other recipients.
        for(var stream:targets)Thread.startVirtualThread(()->{
            try {
                stream.send(heartbeat ? SseEmitter.event().comment("ping") : SseEmitter.event().data("changed"));
            }catch(IOException | IllegalStateException disconnected){remove(stream);}
        });
    }

    @EventListener
    void shutdown(ContextClosedEvent event){
        List<SseEmitter> active;
        synchronized(connections){active=List.copyOf(connections.keySet());connections.clear();}
        active.forEach(SseEmitter::complete);
    }
}
