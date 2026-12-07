package cn.omix.util.script;

import cn.omix.script.api.Registration;
import cn.omix.script.api.WebPageHandle;
import cn.omix.util.Util;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import im.webui.WebUiRuntime;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.net.URI;
import java.util.concurrent.ConcurrentHashMap;

public final class ScriptWebPages {
    private static final ConcurrentHashMap<String, WebPageHandle> PAGES = new ConcurrentHashMap<>();
    private static volatile WebPageHandle active;

    private ScriptWebPages() {
    }

    public static Registration install(WebPageHandle page) {
        if (PAGES.putIfAbsent(page.id(), page) != null) {
            throw new IllegalArgumentException("Web page exists: " + page.id());
        }
        return () -> {
            PAGES.remove(page.id(), page);
            if (active == page) {
                active = null;
            }
        };
    }

    public static WebPageHandle get(String id, long generation) {
        var page = PAGES.get(id);
        if (page == null || !page.active() || page.generation() != generation) {
            throw new IllegalStateException("Page generation is no longer active");
        }
        return page;
    }

    public static void open(WebPageHandle page) {
        get(page.id(), page.generation());
        active = page;
        String url = WebUiRuntime.getInstance().getScriptPageUrl(page.id(), page.generation());
        WebUiRuntime.getInstance().openExternalUrl(url);
        MutableText link = Text.literal(url).styled(style -> style
                .withColor(Formatting.AQUA)
                .withUnderline(true)
                .withClickEvent(new ClickEvent.OpenUrl(URI.create(url))));
        Util.logToChat(Text.empty()
                .append(Text.literal("Script Page (" + page.id() + "): ").formatted(Formatting.WHITE))
                .append(link));
    }

    public static JsonObject active() {
        JsonObject value = new JsonObject();
        var page = active;
        if (page != null && page.active()) {
            value.addProperty("id", page.id());
            value.addProperty("generation", page.generation());
        }
        return value;
    }

    public static String html(WebPageHandle page) {
        // Install before user markup, so inline scripts may immediately use the bridge.
        return "<!doctype html><meta charset='UTF-8'><script>window.omixScript={send:async(message)=>{const r=await fetch('/api/v1/scripts/pageMessage',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:"
                + new Gson().toJson(page.id()) + ",generation:" + page.generation() + ",message})});const v=await r.json();if(v.error)throw Error(v.error);return v.value;}};</script>" + page.html();
    }
}
