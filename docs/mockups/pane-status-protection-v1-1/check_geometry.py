# SOURCE-derived nominal arithmetic only. Not Android/Compose measurement.
def intersects(a,b): return max(a[0],b[0]) < min(a[2],b[2]) and max(a[1],b[1]) < min(a[3],b[3])
tests=0
for S in [0,24]:
    T=S+60
    stop=(692,S+6,908,S+54)
    os=(0,0,1600,S)
    cluster=(560,T,1040,T+254)
    climate=(728,T,880,T+64)
    thermal=(856,T,1040,T+36)
    misplaced_thermal=(856,S,1040,S+36)
    fan=(886,T+14,962,T+56)
    dial=(974,T+12,1020,T+58)
    assert intersects(misplaced_thermal,stop)
    assert not intersects(thermal,stop) and not intersects(thermal,os)
    # Existing thermal presentation does overlap climate/fan/dial visually.
    assert all(intersects(thermal,x) for x in (climate,fan,dial))
    assert thermal[2]-thermal[0]==184 and thermal[3]-thermal[1]==36
    speed=(676,T+56,924,T+158)
    warning=[(568+i*40,T+16,604+i*40,T+52) for i in range(4)]
    grid=(1518,max(18,S),1586,max(18,S)+64)
    nxt=(1518,94,1586,158)
    for left,right in [(96,560),(1040,1504)]:
        pane=(left,S+64,right,720)
        header=(left,S,right,S+64)
        assert not any(intersects(stop,x) for x in [os,cluster,climate,speed,pane,header,*warning])
        assert stop[3]-stop[1]==48 and stop[2]-stop[0]==216 and cluster[3]-cluster[1]==254
        assert pane[3]-pane[1]==656-S and header[3]-header[1]==64 and not intersects(pane,header)
        assert not intersects(grid,os) and not intersects(grid,nxt)
        assert 616-(T+254)==362-S-60 and 616<620 and 706<720
        assert not intersects(climate,os) and not any(intersects(os,x) for x in warning)
        tests+=1
assert intersects((692,6,908,54),(728,0,880,64))
assert intersects((692,30,908,78),(728,0,880,64))
assert intersects((692,30,908,78),(676,56,924,158))
print(f'PASS: {tests} schematic cases + 3 original REC/AC intersections + 2 thermal-anchor counterexamples; inherited thermal precedence preserved. No physical or Compose fit claim.')
