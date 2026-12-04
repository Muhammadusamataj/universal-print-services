#!/usr/bin/env python3
"""Independent Python decoding of supplied legacy PS/PCL samples; no project decoder imports."""
import base64
import re
from pathlib import Path
root = Path(__file__).resolve().parents[1]
def unpack(data):
    out, i = bytearray(), 0
    while i < len(data):
        n = data[i]; i += 1
        if n == 128: break
        if n < 128:
            assert i+n+1 <= len(data)
            out.extend(data[i:i+n+1]); i += n+1
        else:
            assert i < len(data)
            out.extend([data[i]] * (257-n)); i += 1
    return bytes(out)
text = (root/'samples/test-2pages.ps').read_text('latin1')
pages=[]
for m in re.finditer(r'/Width (\d+) /Height (\d+).*?>> image\n(.*?)~>', text, re.S):
    w,h = int(m[1]),int(m[2]); bits=unpack(base64.a85decode(re.sub(r'\s+','',m[3]).encode()))
    assert len(bits)==((w+7)//8)*h
    pages.append((w,h,bits))
assert len(pages)==2
for name in ['test-2pages-hp3390.pcl','test-2pages-generic.pcl']:
    data=(root/'samples'/name).read_bytes(); i=0; raster=[]; rows=None; widths=[]; heights=[]
    while i<len(data):
        if data[i]!=27: i+=1;continue
        m=re.match(rb'\x1b([&*%])([a-z]*)(-?\d+)([A-Z])',data[i:i+40])
        if not m: i+=2 if data[i:i+2]==b'\x1bE' else 1;continue
        group,sub,num,term=m.groups();n=int(num);i+=len(m[0])
        if (group,sub,term)==(b'*',b'r',b'S'): widths.append(n)
        if (group,sub,term)==(b'*',b'r',b'T'): heights.append(n)
        if (group,sub,term)==(b'*',b'r',b'A'): rows=[];raster.append(rows)
        if (group,sub,term)==(b'*',b'b',b'W'):
            assert rows is not None and i+n<=len(data)
            rows.append(unpack(data[i:i+n]));i+=n
    assert len(raster)==len(pages)==2
    for k,((w,h,bits),rows) in enumerate(zip(pages,raster)):
        inset=48;rb=(w+7)//8;prb=(w-2*inset+7)//8
        assert widths[k]==w-2*inset and heights[k]==h-2*inset and len(rows)==heights[k]
        for y,row in enumerate(rows):
            assert row==bits[(y+inset)*rb+inset//8:(y+inset)*rb+inset//8+prb],(name,k,y)
    print(f'{name}: 2 pages; every decoded row matches the cropped supplied PostScript source')
