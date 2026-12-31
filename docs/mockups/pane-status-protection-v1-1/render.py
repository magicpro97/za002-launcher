from pathlib import Path
from xml.sax.saxutils import escape
out=Path(__file__).parent
W,H=1680,4350
parts=[f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">']
def rect(x,y,w,h,fill,stroke=None,rx=0):
    parts.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{rx}" fill="{fill}"'+(f' stroke="{stroke}"' if stroke else '')+'/>')
def text(x,y,t,size=18,col="#132b3d",anchor="start",bold=False):
    parts.append(f'<text x="{x}" y="{y}" font-family="DejaVu Sans" font-size="{size}" font-weight="{700 if bold else 400}" text-anchor="{anchor}" fill="{col}">{escape(t)}</text>')
def circle(x,y,r,fill,stroke=None):
    parts.append(f'<circle cx="{x}" cy="{y}" r="{r}" fill="{fill}"'+(f' stroke="{stroke}"' if stroke else '')+'/>')
def chip(x,y,w,h,t,fill,ink,fs=16):
    rect(x,y,w,h,fill,None,min(12,h/3));text(x+w/2,y+h/2+fs*.34,t,fs,ink,"middle",True)
def panel(y,side,S,night,rec=True,thermal="NORMAL"):
    bg="#181d24" if night else "#e9edf2"; ink="#f1f4fb" if night else "#111d2a"; muted="#acb6c3" if night else "#536578"; border="#394451" if night else "#c2ccd7"; block="#28323d" if night else "#d6e0eb"; blue="#39779e" if night else "#1e6794"; white="#fff"
    parts.append(f'<g transform="translate(40,{y})">')
    rect(0,0,1600,720,bg,border,8)
    if S:
        rect(0,0,1600,S,"#202832");text(10,17,"09:15   ◉",13,white);text(1587,17,"4G  ▮▮▮  ▱",13,white,"end")
    for x in [95,559,1039,1503]:rect(x,S,1,720-S,border)
    for x in [96,1040]:rect(x,S,464,64,bg,border)
    # example clocks/direct controls, no promise of actual network eligibility
    text(112,S+29,"09:15",25,ink,bold=True);text(112,S+49,"Thứ hai, 28/12",14,muted)
    chip(240,S,64,64,"Wi-Fi",blue,white,14);chip(312,S,64,64,"4G",blue,white,18)
    chip(455,S,97,64,"♟  REC" if rec else "♟", "#b13238" if rec else block,white if rec else ink,17)
    if side=="left":
        chip(1048,S,64,64,"Nhạc",blue,white);chip(1120,S,64,64,"Lịch",blue,white)
        chip(1344,S,152,64,"↔  Đưa sang phải",block,ink,15)
    else:
        chip(1362,S,64,64,"↗","#2c774c",white,30);chip(1432,S,64,64,"×","#b13238",white,32)
    # active foreign window, no fake decoration
    x=96 if side=="left" else 1040; rect(x,64+S,464,656-S,block,border)
    text(x+232,(64+S+720)/2-4,"Ứng dụng trong pane",26,muted,"middle",True)
    text(x+232,(64+S+720)/2+25,f"{'TRÁI' if side=='left' else 'PHẢI'}  •  464 × {656-S}dp",15,muted,"middle")
    if side=="left":
        rect(1040,64+S,464,148,bg,border);text(1068,110+S,"09:15",40,ink,bold=True);text(1068,144+S,"Đà Nẵng    25°C",20,ink)
        rect(1040,212+S,464,154,bg,border);text(1272,300+S,"|◀     ▶     ▶|",36,ink,"middle")
        rect(1040,366+S,464,354-S,bg,border);text(1272,405+S,"Tháng 12, 2026",24,ink,"middle",True)
        for i,t in enumerate("CN T2 T3 T4 T5 T6 T7".split()):text(1075+i*65,438+S,t,13,muted,"middle")
        for j in range(31):
            row,col=divmod(j+2,7);text(1075+col*65,470+S+row*41,str(j+1),17,ink,"middle")
    else:
        chip(112,80+S,432,48,"Trái   •   Phải   •   Toàn màn",block,ink)
        for j,t in enumerate(["Nhạc","Bản đồ","Lịch","Camera","Trình duyệt","Đồng hồ","Danh bạ","Drive","Tệp","Gmail","Maps","Tin nhắn"]):
            row,col=divmod(j,4);xx=150+col*109;yy=171+S+row*148
            circle(xx,yy,32,block,border);text(xx,yy+7,["♪","▲","28","◉","⊙","◷","●","△","▤","✉","◆","≡"][j],22,ink,"middle");text(xx,yy+54,t,13,ink,"middle")
    # fixed rail hit boxes. B first right top shifts by 6 only; others untouched.
    for j,(t,cy) in enumerate(zip(["⚙","●","▲","♫","◉","≡"],[76,182,297,411,526,641])):
        rect(14,cy-32,68,64,bg,border,10);text(48,cy+7,t,27,ink,"middle")
    for j,(t,cy) in enumerate(zip(["▦","↔","↗","×","♫"],[50,126,202,278,354])):
        top=max(S,cy-32) if j==0 else cy-32
        rect(1518,top,68,64,bg,border,10);text(1552,top+41,t,27,ink,"middle")
    rect(1518,414,66,200,block,border,33);text(1551,479,"+",34,ink,"middle");text(1551,581,"−",34,ink,"middle");circle(1552,678,28,bg,ink);text(1552,685,"360",15,ink,"middle",True)
    # dedicated, stable slot; no fake OS UI
    if rec:
        chip(692,S+6,216,48,"●  REC  03:12  •  DỪNG","#ad2935",white,15)
    # telemetry retains exactly 254dp and its original position offsets
    T=S+60
    # warning icons illustrated non-OEM symbols/labels, actual rect source
    for i,t in enumerate(["P!","CỬA","CỐP","BELT"]):
        xx=568+i*40;rect(xx,T+16,36,36,block,border,5);text(xx+18,T+39,t,10,ink,"middle",True)
    # this visible outline is schematic hit boundary, not a new production border
    rect(728,T,152,64,"none",border,6);text(804,T+38,"L 22.5  R 24  AC",13,ink,"middle")
    chip(886,T+14,76,42,"❋  3",block,ink);circle(997,T+35,23,block,border);text(997,T+40,"°C",13,ink,"middle")
    text(597,T+92,"←",28,ink,"middle");text(1022,T+92,"→",28,ink,"middle")
    text(610,T+135,"◁ ◉ ▷",18,muted,"middle");text(980,T+135,"CAN",18,muted,"middle")
    text(800,T+143,"0",86,ink,"middle",True);text(800,T+182,"km/h",22,ink,"middle")
    text(574,T+224,"READY ECO",14,"#30a45a",bold=True);text(785,T+232,"P",46,"#30a45a","middle",True);text(1028,T+225,"156 km  73%",16,ink,"end")
    rect(600,T+244,400,6,border,None,3);rect(600,T+244,292,6,"#2b9c58",None,3)
    # thermal is existing z-priority sibling, translated with telemetry, not REC
    if thermal != "NORMAL":
        rect(856,T,184,36,"#513414",None,18)
        text(948,T+23,"ADAS giảm nhịp" if thermal=="REDUCED" else "ADAS tạm dừng",14,"#fff","middle")
    # no live camera claim; only decorative illustrative car
    C=T+254
    text(800,C+34,"VF3",38,ink,"middle",True)
    text(800,C+66,"Vùng mẫu xe / ADAS",15,muted,"middle")
    text(800,C+86,f"480 × {616-C}dp • chưa kiểm camera",13,muted,"middle")
    rect(755,C+110,90,min(118,616-C-125),block,border,29)
    for k,t in enumerate(["Nhập model","360","ADAS"]):chip(572+k*155,620,145,48,t,blue if k==1 else block,white if k==1 else ink,17)
    text(800,696,"Vị trí hiện tại",15,muted,"middle")
    parts.append('</g>')
rect(0,0,W,H,"#dfe7ed");text(40,55,"ZA002 • Pane status v1.1 / REC không che cảnh báo",40,bold=True)
text(40,90,"Bổ sung cần duyệt • sơ đồ 1600×720 mdpi theo source c4b95c4b • không phải ảnh đo trên xe",21,"#425b70")
text(40,126,"V1: pill nằm ở y6–54, chồng vùng AC 152×64dp. Dời riêng +S vẫn có thể che AC và tốc độ.",20,"#ab2935",bold=True)
text(40,153,"V1.1: giữ 60dp riêng ở tâm ngay khi chọn profile đỗ an toàn; REC OFF để trống, REC ON không dời bố cục.",19,"#425b70")
for y,side,S,night in [(220,"left",0,False),(1040,"left",24,False),(1860,"right",0,True),(2680,"right",24,True)]:
    text(40,y-18,f"{'A' if S==0 else 'B'}  •  {'NIGHT' if night else 'DAY'}  •  Pane {'trái' if side=='left' else 'phải'}  •  REC ON",27,bold=True)
    thermal = "REDUCED" if S and side=="left" else "SUSPENDED" if S else "NORMAL"
    panel(y,side,S,night,thermal=thermal)
    text(40,y+750,f"Header y{S}–{64+S}, pane y{64+S}–720; REC x692–908 y{S+6}–{S+54}; telemetry y{S+60}–{S+314}; ADAS {362-S-60}dp • {thermal}.",18,"#425b70")
# comparison source-coordinate crop, both states exact same row geometry
text(40,3485,"So sánh vùng giữa B • REC OFF / ON: cùng slot, không đổi khi bắt đầu hoặc dừng ghi",24,bold=True)
for x,rec in [(40,False),(860,True)]:
    parts.append(f'<g transform="translate({x},3510)">')
    rect(0,0,780,225,"#e9edf2","#bac5cd",8)
    text(16,26,"REC ON" if rec else "REC OFF",16,"#425b70",bold=True)
    rect(150,32,480,24,"#202832");text(390,49,"OS / S = 24dp (minh hoạ)",13,"#fff","middle")
    rect(150,56,480,60,"none","#3e789e")
    if rec:chip(282,62,216,48,"●  REC  03:12  •  DỪNG","#ad2935","#fff",15)
    else:text(390,92,"Dải REC trống",15,"#64768c","middle")
    rect(150,116,480,64,"none","#3e789e")
    for i,t in enumerate(["P!","CỬA","CỐP","BELT"]):chip(158+i*40,132,36,36,t,"#d6e0eb","#111d2a",10)
    rect(318,116,152,64,"none","#9aafc0",6);text(394,154,"L 22.5  R 24  AC",13,"#111d2a","middle")
    text(390,208,"Hàng cảnh báo + AC giữ nguyên 64dp",15,"#425b70","middle")
    parts.append('</g>')
text(40,3775,"Nhiệt/RAM • REDUCED và SUSPENDED giữ ưu tiên cũ, không đè REC",24,bold=True)
for x,thermal in [(40,"REDUCED"),(860,"SUSPENDED")]:
    parts.append(f'<g transform="translate({x},3800)">')
    rect(0,0,780,225,"#e9edf2","#bac5cd",8)
    text(16,26,thermal,16,"#425b70",bold=True)
    rect(150,32,480,24,"#202832");text(390,49,"OS / S = 24dp",13,"#fff","middle")
    rect(150,56,480,60,"none","#3e789e")
    chip(282,62,216,48,"●  REC  03:12  •  DỪNG","#ad2935","#fff",15)
    rect(150,116,480,64,"none","#3e789e")
    for i,t in enumerate(["P!","CỬA","CỐP","BELT"]):chip(158+i*40,132,36,36,t,"#d6e0eb","#111d2a",10)
    rect(318,116,152,64,"none","#9aafc0",6);text(394,154,"L 22.5  R 24  AC",13,"#111d2a","middle")
    chip(446,116,184,36,"ADAS giảm nhịp" if thermal=="REDUCED" else "ADAS tạm dừng","#513414","#fff",14)
    text(390,208,"Thermal 184×36dp; AC/fan có thể bị che như trước",15,"#425b70","middle")
    parts.append('</g>')
text(40,4060,"S phải được đo và kiểm tra đủ chỗ trên thiết bị, không dùng 24dp làm mặc định.",20,"#425b70")
text(40,4095,"Không thu nhỏ nút, chữ, cảnh báo, thay biến đổi camera, che OS / OEM hay tự đổi pane khi đang lái.",20,"#425b70")
text(40,4130,"Nếu camera/ADAS, locale/font, khung hệ thống hoặc bố cục không đủ chỗ: không mở profile pane mới.",20,"#ad2935",bold=True)
text(40,4165,"Các glyph, giờ, số và nội dung pane trong sơ đồ chỉ minh hoạ. Không khẳng định quyền ẩn thanh của app khác.",18,"#425b70")
text(40,4200,"Nút dừng REC giữ một chạm, chiều cao thật 48dp; chiều rộng 216dp chỉ là ví dụ, đo text + padding thực.",18,"#425b70")
text(40,4235,"Không đổi profile khi REC bật/tắt, thanh hiện/ẩn tạm, đổi focus, IME hoặc reverse; giữ ưu tiên OEM.",18,"#425b70")
text(40,4270,"Nhãn thermal trong hình rút gọn để chỉ hình học; giữ nguyên text production, kiểm đo đủ đọc khi triển khai.",17,"#425b70")
parts.append('</svg>')
(out/'za002-pane-status-protection-v1-1-r2.svg').write_text('\n'.join(parts))
