package ru.bytewizard.refinedstoragemonitor;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToDoubleFunction;

final class Dashboard extends Screen {
    private static final int PANEL=0xff121c29, SURFACE=0xff1a2737, HOVER=0xff263a50,
            IN=0xff64e6bb, OUT=0xff87baff, TEXT=0xfff1f6fc, FAINT=0xffa3b6cd, WARN=0xffffbd74;
    private static final String[] TABS={"Обзор","Узлы","Ресурсы","Сигналы","Графики","Карта","EMC","Сеть"};
    private record Hit(int x,int y,int w,int h,Runnable click) {}
    private final List<Hit> hits = new ArrayList<>();
    private Snapshot view;
    private int tab, scroll, maxScroll, metric, dim, axis, left, top, w, h, mx, my;
    private boolean fluids, frozen, filter;
    private Snapshot.Row detail;
    private String query="";
    private List<Component> tooltip;
    private Snapshot latest;
    private List<Snapshot.Row> visibleRows = List.of();
    private Snapshot lastFiltered;
    private String lastTerm;
    private boolean lastFluids;
    private int lastTab;

    private Emc.Report account, latestAccount;
    private boolean personal, journal, ranking;
    private static final int NET = 0xffffce7b;

    Dashboard(Snapshot s, Emc.Report personalData) {
        super(Component.literal("Refined Storage Monitor"));
        latest=view=s;
        account=latestAccount=personalData;
    }

    void update(Snapshot s, Emc.Report personalData) {
        latestAccount=personalData;
        latest=s;
        if (frozen) return;
        if (view.id()!=s.id()) clearSelection();
        view=s;
        account=personalData;
        if (detail!=null) {
            var old=detail;
            detail=rows().stream().filter(r -> same(r,old)).findFirst().orElse(null);
        }
    }

    private static boolean same(Snapshot.Row a,Snapshot.Row b) {
        return a.name().equals(b.name()) && a.dimension().equals(b.dimension())
                && a.x()==b.x() && a.y()==b.y() && a.z()==b.z();
    }

    private void clearSelection() { scroll=dim=0; query=""; filter=false; detail=null; }
    private void change(int page) { tab=page; clearSelection(); }
    private void select(int delta) {
        var ids = view.networks();
        if (ids.isEmpty()) return;
        frozen=false;
        int next = Math.floorMod(ids.indexOf(view.id())+delta,ids.size());
        PacketDistributor.sendToServer(new Wire.Select(ids.get(next)));
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() {
        if (minecraft.getConnection()!=null) PacketDistributor.sendToServer(new Wire.Select(-1));
        super.removed();
    }

    private static String num(double n) {
        if (n<0) return "-"+num(-n);
        if (n>=1e15) return String.format(Locale.ROOT,"%.1e",n);
        if (n>=1e12) return decimal(n/1e12)+"T";
        if (n>=1e9) return decimal(n/1e9)+"G";
        if (n>=1e6) return decimal(n/1e6)+"M";
        if (n>=1e4) return decimal(n/1e3)+"k";
        return decimal(n);
    }
    private static String decimal(double n) {
        return n==Math.rint(n) ? Long.toString((long)n) : String.format(Locale.ROOT,"%.1f",n);
    }
    private static String pos(Snapshot.Row r) { return r.x()+" "+r.y()+" "+r.z(); }
    private static String label(String name) {
        return name.replace("minecraft:","").replace("external_storage","Внешнее хранилище")
                .replace("importer","Импортёр").replace("exporter","Экспортёр")
                .replace("disk_drive","Дисковод").replace("controller","Контроллер")
                .replace("cable","Кабель").replace('_',' ');
    }
    private boolean inside(int x,int y,int width,int height) {
        return mx>=x && mx<x+width && my>=y && my<y+height;
    }
    private void box(GuiGraphics g,int x,int y,int width,int height,int color) {
        g.fill(x+2,y,x+width-2,y+height,color);
        g.fill(x,y+2,x+width,y+height-2,color);
        g.fill(x+1,y+1,x+width-1,y+height-1,color);
    }
    private void write(GuiGraphics g,String s,int x,int y,int color,int limit) {
        if (limit<6) return;
        if (font.width(s)>limit) s=font.plainSubstrByWidth(s,Math.max(0,limit-font.width("…")))+"…";
        g.drawString(font,s,x,y,color,false);
    }
    private void button(GuiGraphics g,String s,int x,int y,int width,boolean selected,Runnable run) {
        boolean hover = inside(x,y,width,17);
        box(g,x,y,width,17,hover?HOVER:selected?0xff19463f:SURFACE);
        write(g,s,x+Math.max(3,(width-font.width(s))/2),y+5,selected?IN:hover?TEXT:FAINT,width-5);
        hits.add(new Hit(x,y,width,17,run));
    }
    private void tip(String... lines) {
        tooltip=new ArrayList<>();
        for (String line : lines) if (!line.isBlank()) tooltip.add(Component.literal(line));
    }
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta) {
        mx=mouseX; my=mouseY; hits.clear(); tooltip=null; maxScroll=0;
        w=Math.min(610,width-12); h=Math.min(368,height-12);
        left=(width-w)/2; top=(height-h)/2;
        g.fill(0,0,width,height,0x99050910);
        box(g,left,top,w,h,0xff0d1520);
        int x=left+8, y=top+7, bw=w-16;
        for (int j=0;j<3;j++) g.fill(x+j*5,y+11-j*3,x+j*5+3,y+15,IN);
        write(g,w<410?"RS Monitor":"Refined Storage Monitor",x+19,y+5,TEXT,bw-208);
        int right=x+bw;
        button(g,"<",right-183,y,17,false,()->select(-1));
        write(g,"Сеть "+view.id(),right-161,y+5,TEXT,52);
        button(g,">",right-109,y,17,false,()->select(1));
        button(g,frozen?"Далее":view.running()?"Пауза":"Стоп",right-88,y,66,frozen,()->{
            frozen=!frozen; if (!frozen) update(latest,latestAccount);
        });
        if (inside(right-88,y,66,17)) tip("Пауза экрана · сбор на сервере продолжается","Управление сбором: /rsmonitor start или stop");
        button(g,"×",right-18,y,18,false,this::onClose);
        y+=23;
        int spare=bw+2;
        for (String name:TABS) spare-=font.width(name);
        boolean wrap=spare<9*TABS.length;
        int offset=0;
        for (int i=0;i<TABS.length;i++) {
            if (wrap && i==4) { y+=19; offset=0; }
            int idx=i;
            int size=wrap ? (bw+2)/4 : font.width(TABS[i]) + spare*(i+1)/TABS.length-spare*i/TABS.length;
            button(g,TABS[i],x+offset,y,size-2,tab==i,()->change(idx));
            offset+=size;
        }
        y+=23;
        int body=top+h-23-y;
        if (view.id()==0 && tab!=6) {
            box(g,x,y,bw,body,PANEL);
            write(g,"Нет загруженных сетей Refined Storage",x+10,y+12,TEXT,bw-20);
            write(g,"Подойди к подключённому контроллеру.",x+10,y+30,FAINT,bw-20);
        } else switch (tab) {
            case 0 -> overview(g,x,y,bw,body);
            case 1,2 -> table(g,x,y,bw,body);
            case 3 -> alerts(g,x,y,bw,body);
            case 4 -> charts(g,x,y,bw,body);
            case 5 -> map(g,x,y,bw,body);
            case 6 -> emc(g,x,y,bw,body);
            case 7 -> network(g,x,y,bw,body);
        }
        var s=view.latest();
        String status=!view.running()?"Сбор выключен":frozen?"Кадр закреплён":view.history().isEmpty()?"Замер…":"Сбор включён";
        write(g,status,x,top+h-15,view.running()&&!frozen?IN:WARN,95);
        String health=num(s.tps())+" TPS   "+num(s.mspt())+" ms   "+view.nodes()+" узл.   "+view.alerts().size()+" сигн.";
        write(g,health,Math.max(x+96,right-font.width(health)),top+h-15,FAINT,bw-96);
        if (tooltip!=null) g.renderComponentTooltip(font,tooltip,mx,my);
    }

    private static String signed(double value) { return (value>0?"+":"")+num(value); }
    private static String fe(long value) { return value==Long.MAX_VALUE?"∞":num(value); }

    private int cardHeight() { return h<280 && tab>=6 ? 26 : 38; }

    private void emc(GuiGraphics g,int x,int y,int b,int height) {
        if (!view.emcIssue().isEmpty()) {
            box(g,x,y,b,height,PANEL);
            write(g,view.emcIssue(),x+9,y+10,WARN,b-18);
            write(g,"Для расчёта EMC нужен ProjectE на сервере.",x+9,y+26,FAINT,b-18);
            return;
        }
        int third=b/3;
        button(g,"Предметы RS",x,y,third-2,!personal&&!ranking,()->{personal=ranking=false;scroll=0;});
        button(g,"Мой EMC",x+third,y,third-2,personal,()->{personal=true;ranking=false;scroll=0;});
        button(g,"Топ ресурсов",x+2*third,y,b-2*third,ranking,()->{ranking=true;personal=false;scroll=0;});
        if(inside(x,y,third,17)) tip("Стоимость перемещённых предметов","Цены ProjectE на момент операции");
        if(inside(x+third,y,third,17)) tip("Изменения личного счёта за тик","Учитываются все источники, включая другие сети");
        y+=20; height-=20;
        var report=personal?account:view.emc();
        if(report==null) {
            write(g,personal?"Личный счёт недоступен":"Выбери загруженную сеть RS",x+6,y+9,FAINT,b-12);
            return;
        }
        if(ranking) {
            var list=report.sources();
            write(g,"За сессию",x+6,y+4,FAINT,b/2-6);
            write(g,"Вход EMC",x+b/2,y+4,IN,b/4);
            write(g,"Выход EMC",x+b*3/4,y+4,OUT,b/4);
            int visible=(height-36)/18;
            maxScroll=Math.max(0,list.size()-visible);
            scroll=Math.min(maxScroll,scroll);
            if(list.isEmpty()) write(g,"Нет предметов с ценой EMC",x+6,y+24,FAINT,b-12);
            for(int i=0;i<visible && scroll+i<list.size();i++) {
                var source=list.get(scroll+i);
                int yy=y+17+i*18;
                box(g,x,yy,b-5,16,PANEL);
                write(g,label(source.name()),x+6,yy+4,TEXT,b/2-12);
                write(g,num(source.in().doubleValue()),x+b/2,yy+4,IN,b/4-5);
                write(g,num(source.out().doubleValue()),x+b*3/4,yy+4,OUT,b/4-6);
                if(inside(x,yy,b,16)) tip(source.name(),"Вход  "+source.in(),"Выход  "+source.out());
            }
            rail(g,x+b-2,y+17,visible*18,visible);
            write(g,"Без цены EMC, шт.   "+report.unpriced(),x+5,y+height-13,FAINT,b-10);
            return;
        }
        var p=report.latest();
        int col=(b-8)/3;
        card(g,x,y,col,"Вход / с",num(p.rate(p.in())),IN);
        card(g,x+col+4,y,col,"Выход / с",num(p.rate(p.out())),OUT);
        card(g,x+2*col+8,y,b-2*col-8,"Баланс / с",signed(p.rate(p.balance())),NET);
        if(inside(x,y,b,cardHeight())) tip("EMC за интервал","Вход  "+p.in(),"Выход  "+p.out(),"Баланс  "+p.balance());
        series(g,x,y+cardHeight()+3,b,height-cardHeight()-26,personal?"Личный EMC / с":"EMC предметов / с",
                report.history(),s->s.rate(s.in()),s->s.rate(s.out()),s->s.rate(s.balance()));
        int bottom=y+height-20;
        box(g,x,bottom,b,20,SURFACE);
        var all=report.session();
        double rate=all.rate(all.balance());
        write(g,"Итог  "+signed(all.balance().doubleValue()),x+5,bottom+6,TEXT,third-6);
        write(g,"Час  "+signed(rate*3600),x+third+4,bottom+6,FAINT,third-5);
        write(g,"Сутки  "+signed(rate*86400),x+2*third+3,bottom+6,FAINT,third-4);
        if(inside(x,bottom,b,20)) tip("Сессия · завершённые замеры","Вход  "+all.in(),"Выход  "+all.out(),
                "Баланс  "+all.balance(),"Прогноз по средней скорости за сессию");
    }

    private void network(GuiGraphics g,int x,int y,int b,int height) {
        var p=view.power();
        if(p==null) { write(g,"Нет данных · см. сигналы",x+6,y+9,WARN,b-12); return; }
        int col=(b-8)/3;
        card(g,x,y,col,"Узлы",Integer.toString(view.nodes()),TEXT);
        card(g,x+col+4,y,col,"Запрос FE/t",fe(p.demand()),OUT);
        card(g,x+2*col+8,y,b-2*col-8,"Расход FE/t",num(p.used()),IN);
        if(inside(x,y,b,cardHeight())) tip("Контроллеры  "+p.controllers(),"Запрос всех узлов  "+p.demand()+" FE/t",
                "Выдано сетью  "+decimal(p.used())+" FE/t",
                p.incoming()==null?"Приток неизвестен":"Расчётный приток  "+decimal(p.incoming())+" FE/t",
                p.incoming()==null?"":"Баланс  "+signed(p.incoming()-p.used())+" FE/t");
        y+=cardHeight()+3; height-=cardHeight()+3;
        box(g,x,y,b,21,SURFACE);
        write(g,"Буфер   "+fe(p.stored())+" / "+fe(p.capacity())+" FE",x+6,y+6,TEXT,b*2/3-9);
        int start=x+b*2/3,end=x+b-7;
        g.fill(start,y+8,end,y+13,HOVER);
        if(p.capacity()>0) {
            double fill=Math.clamp((double)p.stored()/p.capacity(),0,1);
            g.fill(start,y+8,start+(int)((end-start)*fill),y+13,fill<0.15?WARN:IN);
        }
        if(inside(x,y,b,21)) tip("Доступный буфер сети",p.stored()+" / "+p.capacity()+" FE",
                p.required()?"Питание требуется":"Расход энергии отключён в RS");
        y+=24; height-=24;
        button(g,journal?"Устройства":"Журнал",x+b-80,y,80,journal,()->{journal=!journal;scroll=0;});
        String message=p.status()+"   ·   "+p.controllers()+" контр.";
        write(g,message,x+4,y+5,p.required()&&!p.status().equals("Питание есть")?WARN:IN,b-89);
        if(inside(x,y,b-82,17)) tip(message,"Состояние питания на последнем замере");
        y+=20; height-=20;
        int a=x+b*49/100,c=x+b*65/100,d=x+b*81/100;
        if(!journal) {
            write(g,"Тип устройства",x+5,y+3,FAINT,a-x-7);
            write(g,"Всего",a,y+3,TEXT,c-a-2);
            write(g,"Акт.",c,y+3,IN,d-c-2);
            write(g,"FE/t",d,y+3,OUT,x+b-d-4);
            y+=15; height-=15;
        }
        int size=journal?p.events().size():p.groups().size();
        int visible=Math.max(1,height/17);
        maxScroll=Math.max(0,size-visible);
        scroll=Math.min(scroll,maxScroll);
        if(size==0) write(g,"Ожидание замера",x+5,y+4,FAINT,b-10);
        for(int i=0;i<visible && i+scroll<size;i++) {
            int yy=y+i*17;
            boolean over=inside(x,yy,b-4,16);
            box(g,x,yy,b-4,16,over?HOVER:PANEL);
            if(journal) {
                String event=p.events().get(i+scroll);
                write(g,event,x+5,yy+4,TEXT,b-13);
                if(over) tip("Номер замера и событие",event);
            } else {
                var group=p.groups().get(i+scroll);
                String id=group.id();
                String name=id.startsWith("refinedstorage:")?label(id.substring("refinedstorage:".length())):label(id);
                ResourceLocation key=ResourceLocation.tryParse(id);
                int pad=5;
                if (key!=null && id.contains(":")) {
                    var block=BuiltInRegistries.BLOCK.getOptional(key).orElse(null);
                    if (block!=null) {
                        name=block.getName().getString();
                        ItemStack icon=block.asItem().getDefaultInstance();
                        if (!icon.isEmpty()) { g.renderFakeItem(icon,x+3,yy); pad=23; }
                    }
                }
                write(g,name,x+pad,yy+4,TEXT,a-x-pad-4);
                write(g,Integer.toString(group.count()),a,yy+4,TEXT,c-a-2);
                write(g,Integer.toString(group.active()),c,yy+4,group.active()==group.count()?IN:WARN,d-c-2);
                write(g,fe(group.demand()),d,yy+4,OUT,x+b-d-6);
                if(over) tip(name,id,"Активны  "+group.active()+" / "+group.count(),"Запрос группы  "+group.demand()+" FE/t");
            }
        }
        rail(g,x+b-2,y,visible*17,visible);
    }

    private void overview(GuiGraphics g,int x,int y,int b,int height) {
        var m=view.latest();
        int col=(b-8)/3;
        card(g,x,y,col,"Вход / с",num(m.rate(m.in())),IN);
        card(g,x+col+4,y,col,"Выход / с",num(m.rate(m.out())),OUT);
        card(g,x+2*col+8,y,b-2*col-8,"Операции / с",num(m.rate(m.operations())),TEXT);
        int chartH=height-72;
        chart(g,x,y+43,b,chartH,"Предметы / с",s->s.rate(s.in()),s->s.rate(s.out()));
        int bottom=y+height-24;
        box(g,x,bottom,b,24,SURFACE);
        String cap = view.capacity()>0 ? num(view.used())+" / "+num(view.capacity()) : "нет данных";
        write(g,"Диски и блоки   "+cap,x+7,bottom+8,TEXT,b*2/3-9);
        if (inside(x,bottom,b,24)) tip("Сумма единиц внутренних накопителей","Предметы и мБ вместе · внешние хранилища исключены");
        int start=x+b*2/3;
        g.fill(start,bottom+10,x+b-8,bottom+14,HOVER);
        if (view.capacity()>0) g.fill(start,bottom+10,start+(int)((b-8-b*2/3)*Math.clamp((double)view.used()/view.capacity(),0,1)),bottom+14,IN);
    }

    private void card(GuiGraphics g,int x,int y,int width,String label,String value,int color) {
        box(g,x,y,width,cardHeight(),PANEL);
        if (cardHeight()==26) {
            write(g,label,x+6,y+3,FAINT,width-10);
            write(g,value,x+6,y+15,color,width-10);
            return;
        }
        write(g,label,x+7,y+6,FAINT,width-12);
        g.pose().pushPose();
        g.pose().translate(x+7,y+19,0);
        g.pose().scale(1.45f,1.45f,1);
        write(g,value,0,0,color,(int)((width-10)/1.45));
        g.pose().popPose();
    }

    private void charts(GuiGraphics g,int x,int y,int b,int height) {
        String[] names={"Предметы","Жидкости","Время","Сервер"};
        for (int i=0;i<4;i++) {
            int j=i;
            button(g,names[i],x+i*b/4,y,b/4-3,metric==i,()->metric=j);
        }
        y+=22; height-=22;
        switch (metric) {
            case 0 -> chart(g,x,y,b,height,"Предметы / с",s->s.rate(s.in()),s->s.rate(s.out()));
            case 1 -> chart(g,x,y,b,height,"мБ / с",s->s.rate(s.fluidIn()),s->s.rate(s.fluidOut()));
            case 2 -> chart(g,x,y,b,height,"Среднее время операции · мкс",Metrics.Sample::micros,null);
            case 3 -> chart(g,x,y,b,height,"Сервер · мс на тик",Metrics.Sample::mspt,null);
        }
    }

    private void chart(GuiGraphics g,int x,int y,int b,int height,String title,
                       ToDoubleFunction<Metrics.Sample> a,ToDoubleFunction<Metrics.Sample> c) {
        series(g,x,y,b,height,title,view.history(),a,c,null);
    }

    private <T> void series(GuiGraphics g,int x,int y,int b,int height,String title,List<T> data,
                            ToDoubleFunction<T> a,ToDoubleFunction<T> c,ToDoubleFunction<T> balance) {
        box(g,x,y,b,height,PANEL);
        write(g,title,x+8,y+7,TEXT,b-157);
        if (balance!=null) write(g,"Баланс",x+b-142,y+7,NET,50);
        if (c!=null) {
            write(g,"Вход",x+b-89,y+7,IN,36);
            write(g,"Выход",x+b-49,y+7,OUT,43);
        }

        if (data.isEmpty()) { write(g,"Собираем данные…",x+8,y+25,FAINT,b-16); return; }
        double max=1,min=0;
        for (var s:data) {
            max=Math.max(max,Math.max(a.applyAsDouble(s),c==null?0:c.applyAsDouble(s)));
            if (balance!=null) min=Math.min(min,balance.applyAsDouble(s));
        }
        boolean compact=height<90;
        int l=x+49,r=x+b-10,base=y+height-(compact?7:14),ph=base-y-23;
        if (ph<6) return;
        for(int i=0;i<3;i++) {
            int gy=base-i*ph/2;
            g.hLine(l,r,gy,HOVER);
            write(g,num(min+(max-min)*i/2),x+5,gy-4,FAINT,42);
        }
        if(min<0) g.hLine(l,r,base-(int)(-min/(max-min)*ph),0xff55728a);
        int count=data.size();
        plot(g,data,l,r,base,ph,min,max,a,IN);
        if(c!=null) plot(g,data,l,r,base,ph,min,max,c,OUT);
        if(balance!=null) plot(g,data,l,r,base,ph,min,max,balance,NET);
        if (!compact) {
            write(g,"120 замеров",l,base+4,FAINT,95);
            write(g,"сейчас",r-35,base+4,FAINT,40);
        }
        if (inside(l,y+18,r-l+1,ph+7)) {
            int ago=Math.round((r-mx)*119f/(r-l));
            if (ago<count) {
                var s=data.get(count-1-ago);
                g.vLine(mx,base-ph,base,FAINT);
                tip(title,(c==null?"Значение  ":"Вход  ")+num(a.applyAsDouble(s)),c==null?"":"Выход  "+num(c.applyAsDouble(s)),
                        balance==null?"":"Баланс  "+num(balance.applyAsDouble(s)),
                        s instanceof Metrics.Sample sample?"Тиков в замере  "+sample.ticks():"");
            }
        }
    }

    private static <T> void plot(GuiGraphics g,List<T> data,int l,int r,int base,int ph,double min,double max,
                                 ToDoubleFunction<T> value,int color) {
        int prevX=0,prevY=0;
        for (int i=0;i<data.size();i++) {
            int px=r-(data.size()-1-i)*(r-l)/119;
            int py=base-(int)((value.applyAsDouble(data.get(i))-min)/(max-min)*ph);
            if(i>0) line(g,prevX,prevY,px,py,color);
            prevX=px; prevY=py;
        }
        g.fill(r-1,prevY-1,r+2,prevY+2,color);
    }

    private static void line(GuiGraphics g,int x,int y,int u,int v,int color) {
        if(y==v) { g.hLine(x,u,y,color); return; }
        if(x==u) { g.vLine(x,y,v,color); return; }
        int n=Math.max(Math.abs(x-u),Math.abs(y-v));
        for(int i=0;i<=n;i++) {
            int px=x+(u-x)*i/n,py=y+(v-y)*i/n;
            g.fill(px,py,px+1,py+1,color);
        }
    }

    private List<Snapshot.Row> rows() { return tab==2?view.resources():view.devices(); }

    private void table(GuiGraphics g,int x,int y,int b,int height) {
        if (detail!=null) { details(g,x,y,b); return; }
        button(g,query.isEmpty()&&!filter?"Поиск по названию или XYZ":query+(filter?"_":""),x,y,b-95,filter,()->filter=true);
        button(g,fluids?"мБ / с":"Шт. / с",x+b-91,y,69,fluids,()->{ fluids=!fluids; scroll=0; });
        button(g,"×",x+b-18,y,18,false,this::clearSelection);
        String term=query.toLowerCase(Locale.ROOT);
        if (view!=lastFiltered || !term.equals(lastTerm) || lastFluids!=fluids || tab!=lastTab) {
            lastFiltered=view; lastTerm=term; lastFluids=fluids; lastTab=tab;
            visibleRows=rows().stream().filter(r->tab!=2 || fluids==r.name().startsWith("mB "))
                .filter(r->term.isEmpty() || (r.name()+" "+label(r.name())+" "+pos(r)).toLowerCase(Locale.ROOT).contains(term)).toList();
        }
        var list=visibleRows;
        int a=x+b*46/100,c=x+b*64/100,d=x+b*82/100;
        write(g,tab==2?"Ресурс":"Устройство",x+5,y+24,FAINT,a-x-10);
        write(g,"Вход",a,y+24,IN,c-a);
        write(g,"Выход",c,y+24,OUT,d-c);
        write(g,"мкс/оп",d,y+24,FAINT,x+b-d);
        int size=tab==2?19:29, visible=Math.max(1,(height-37)/size);
        maxScroll=Math.max(0,list.size()-visible);
        scroll=Math.min(scroll,maxScroll);
        if(list.isEmpty()) write(g,"Нет совпадений за время наблюдения",x+6,y+44,FAINT,b-10);
        for(int i=0;i<visible && scroll+i<list.size();i++) {
            var row=list.get(scroll+i);
            var s=row.data();
            int yy=y+36+i*size, mid=yy+(size-9)/2;
            boolean over=inside(x,yy,b-4,size-2);
            box(g,x,yy,b-4,size-2,over?HOVER:PANEL);
            write(g,label(row.name()),x+6,yy+5,row.active()?TEXT:WARN,a-x-11);
            if(tab==1) write(g,pos(row)+"  "+row.dimension().replace("minecraft:",""),x+6,yy+16,FAINT,a-x-12);
            write(g,num(s.rate(fluids?s.fluidIn():s.in())),a,mid,IN,c-a-3);
            write(g,num(s.rate(fluids?s.fluidOut():s.out())),c,mid,OUT,d-c-3);
            write(g,num(s.micros()),d,mid,s.failed()>0?WARN:TEXT,x+b-d-6);
            hits.add(new Hit(x,yy,b-4,size-2,()->{detail=row; filter=false;}));
            if (over) tip(row.name(),row.upgrades(),"Нажми для подробностей");
        }
        rail(g,x+b-2,y+36,visible*size,visible);
    }

    private void details(GuiGraphics g,int x,int y,int b) {
        var row=detail;
        var s=row.data();
        button(g,"< Назад",x,y,58,false,()->detail=null);
        write(g,row.name(),x+65,y+5,TEXT,b-69);
        String sub=tab==2?"По ID ресурса":row.dimension()+"   "+pos(row)+(row.active()?"   В сети":"   Неактивен");
        write(g,sub,x+4,y+23,FAINT,b-8);
        String[] parts={
                "Вход / выход, шт. в сек.",num(s.rate(s.in()))+"  /  "+num(s.rate(s.out())),
                "Вход / выход, мБ в сек.",num(s.rate(s.fluidIn()))+"  /  "+num(s.rate(s.fluidOut())),
                "Шт. за тик, вход / выход",num((double)s.in()/Math.max(1,s.ticks()))+"  /  "+num((double)s.out()/Math.max(1,s.ticks())),
                "Операций / отказов / частично",s.operations()+" / "+s.failed()+" / "+s.partial(),
                "Среднее время",num(s.micros())+" мкс",
                "Циклы / без переноса",s.cycles()+" / "+s.idle(),
                "Нет приёма / нет ресурса",s.blocked()+" / "+s.missing(),
                "Шт. за цикл / циклов в сек.",s.cycles()==0?"—":num((double)(s.in()+s.out())/s.cycles())+" / "+num(s.rate(s.cycles())),
                "Улучшения",row.upgrades().isEmpty()?"—":row.upgrades()
        };
        int rowH=Math.min(23,(top+h-24-y-35)/9);
        for(int i=0;i<parts.length;i+=2) {
            int yy=y+35+(i/2)*rowH;
            g.fill(x,yy,x+b,yy+rowH-1,i%4==0?PANEL:SURFACE);
            write(g,parts[i],x+5,yy+(rowH-8)/2,FAINT,b*59/100-9);
            write(g,parts[i+1],x+b*59/100,yy+(rowH-8)/2,TEXT,b*41/100-5);
            if (inside(x,yy,b,rowH)) tip(parts[i],parts[i+1]);
        }
    }

    private void rail(GuiGraphics g,int x,int y,int height,int visible) {
        if(maxScroll==0) return;
        int len=Math.max(9,height*visible/(visible+maxScroll));
        int sy=y+(height-len)*scroll/maxScroll;
        g.fill(x,sy,x+2,sy+len,OUT);
    }

    private void alerts(GuiGraphics g,int x,int y,int b,int height) {
        var list=view.alerts();
        int visible=height/23;
        maxScroll=Math.max(0,list.size()-visible);
        scroll=Math.min(scroll,maxScroll);
        if(list.isEmpty()) {
            write(g,view.history().isEmpty()?"Ожидание замера":"За последний замер отклонений не обнаружено",x+6,y+9,IN,b-12);
        }
        for(int i=0;i<visible && i+scroll<list.size();i++) {
            int yy=y+i*23;
            String message=list.get(i+scroll);
            box(g,x,yy,b-4,21,PANEL);
            g.fill(x+4,yy+5,x+6,yy+16,WARN);
            write(g,message,x+12,yy+7,TEXT,b-20);
            if(inside(x,yy,b,21)) tip(message);
        }
        rail(g,x+b-2,y,visible*23,visible);
    }

    private void map(GuiGraphics g,int x,int y,int b,int height) {
        var rows=view.devices();
        var dims=rows.stream().map(Snapshot.Row::dimension).filter(s->!s.isEmpty()).distinct().sorted().toList();
        if (dims.isEmpty()) { write(g,"Нет узлов с координатами",x+6,y+8,FAINT,b-12); return; }
        dim=Math.floorMod(dim,dims.size());
        String current=dims.get(dim);
        button(g,current,x,y,b-78,false,()->dim++);
        button(g,axis==0?"X / Z":axis==1?"X / Y":"Z / Y",x+b-75,y,75,false,()->axis=(axis+1)%3);
        y+=22; height-=22;
        box(g,x,y,b,height,PANEL);
        int n=rows.size();
        int[] u=new int[n],v=new int[n];
        int minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxY=Integer.MIN_VALUE;
        for(int i=0;i<n;i++) {
            var r=rows.get(i);
            if (!current.equals(r.dimension())) continue;
            u[i]=axis==2?r.z():r.x(); v[i]=axis==0?r.z():-r.y();
            minX=Math.min(minX,u[i]); maxX=Math.max(maxX,u[i]);
            minY=Math.min(minY,v[i]); maxY=Math.max(maxY,v[i]);
        }
        double scale=Math.min(28,Math.min((b-22.0)/Math.max(1,maxX-minX),(height-33.0)/Math.max(1,maxY-minY)));
        for(int i=0;i<n;i++) {
            u[i]=x+b/2+(int)((u[i]-(maxX+minX)*.5)*scale);
            v[i]=y+(height-13)/2+(int)((v[i]-(maxY+minY)*.5)*scale);
        }
        for(var link:view.links()) {
            int a=link.from(),z=link.to();
            if(current.equals(rows.get(a).dimension()) && current.equals(rows.get(z).dimension()))
                line(g,u[a],v[a],u[z],v[z],0xff476385);
        }
        for(int i=n-1;i>=0;i--) {
            var r=rows.get(i);
            if(!current.equals(r.dimension())) continue;
            int color=!r.active()?WARN:r.name().contains("importer")?IN:r.name().contains("exporter")?OUT:FAINT;
            int radius=r.name().contains("cable")?1:3;
            g.fill(u[i]-radius,v[i]-radius,u[i]+radius+1,v[i]+radius+1,color);
            if(inside(u[i]-4,v[i]-4,9,9)) {
                tip(label(r.name()),pos(r),r.upgrades());
                hits.add(new Hit(u[i]-4,v[i]-4,9,9,()->{change(1); detail=r;}));
            }
        }
        write(g,"Импорт",x+7,y+height-13,IN,55);
        write(g,"Экспорт",x+68,y+height-13,OUT,55);
        write(g,"Неактивен",x+129,y+height-13,WARN,b-135);
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button!=0) return false;
        filter=false;
        for (Hit hit : hits.reversed()) {
            if (x>=hit.x && x<hit.x+hit.w && y>=hit.y && y<hit.y+hit.h) {
                hit.click.run();
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        scroll=Math.clamp(scroll-(int)Math.signum(vertical)*2,0,maxScroll);
        return true;
    }
    @Override public boolean charTyped(char c,int modifiers) {
        if(!filter) return super.charTyped(c,modifiers);
        if (!Character.isISOControl(c) && query.length()<64) { query+=c; scroll=0; }
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==256 && detail!=null) { detail=null; return true; }
        if(filter) {
            if(key==259 && !query.isEmpty()) { query=query.substring(0,query.length()-1); scroll=0; }
            if(key==256 || key==257) filter=false;
            return true;
        }
        if(key==262 || key==263) { change(Math.floorMod(tab+(key==262?1:-1),TABS.length)); return true; }
        return super.keyPressed(key,scan,mods);
    }
}
