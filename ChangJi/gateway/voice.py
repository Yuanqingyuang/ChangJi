"""普通话转写可选适配器。没有配额和服务信息时保持关闭。"""
import base64
import io
import os
import sqlite3
import time
import json
import uuid
import wave
from contextlib import closing
from urllib.request import Request

def audio(data):
    if not (data['schemaVersion']==2 and type(data['durationMs'])==int and 0<data['durationMs']<=60000):
        raise ValueError()
    value=base64.b64decode(data['wav'],validate=True)
    with wave.open(io.BytesIO(value),'rb') as wav:
        if wav.getnchannels()!=1 or wav.getsampwidth()!=2 or wav.getframerate()!=16000:
            raise ValueError()
        if wav.getnframes()>data['durationMs']*16+1 or wav.getnframes()<1:
            raise ValueError()
        frames=wav.readframes(wav.getnframes())
        if len(frames)!=2*wav.getnframes():
            raise ValueError()
    out=io.BytesIO()
    with wave.open(out,'wb') as stripped:
        stripped.setparams((1,2,16000,0,'NONE','NONE'))
        stripped.writeframes(frames)
    return out.getvalue()

def transcribe(data,opener):
    endpoint=os.getenv('CJ_SPEECH_URL','')
    model=os.getenv('CJ_SPEECH_MODEL','')
    quota=int(os.getenv('CJ_SPEECH_DAILY_SECONDS','0'))
    if not (endpoint.startswith('https://') and model and os.getenv('CJ_SPEECH_QUOTE') and quota>0):
        raise ValueError()
    content=audio(data)
    with closing(sqlite3.connect(os.getenv('CJ_USAGE_DB','usage.sqlite'))) as db, db:
        db.execute('CREATE TABLE IF NOT EXISTS voice (ts INTEGER, ms INTEGER)')
        db.execute('BEGIN IMMEDIATE')
        db.execute('DELETE FROM voice WHERE ts<?',(int(time.time())-86400,))
        used=db.execute('SELECT COALESCE(SUM(ms),0) FROM voice').fetchone()[0]
        if used+data['durationMs']>quota*1000:
            raise ValueError()
        db.execute('INSERT INTO voice VALUES (?,?)',(int(time.time()),data['durationMs']))
    boundary=uuid.uuid4().hex
    parts=[]
    for key,value in [('model',model),('language','zh'),('response_format','verbose_json')]:
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="voice.wav"\r\nContent-Type: audio/wav\r\n\r\n'.encode())
    parts.extend([content,f'\r\n--{boundary}--\r\n'.encode()])
    req=Request(endpoint,data=b''.join(parts),headers={'Content-Type':'multipart/form-data; boundary='+boundary,
        'Authorization':'Bearer '+os.environ['CJ_PROVIDER_KEY']})
    with opener.open(req,timeout=28) as res:
        result=json.loads(res.read(262144))
    out=[]
    last=0
    for seg in result['segments'][:100]:
        start=max(0,round(seg['start']*1000))
        end=min(data['durationMs'],round(seg['end']*1000))
        if last<=start<end and 0<len(seg['text'].strip())<=160:
            out.append(dict(startMs=start,endMs=end,text=seg['text'].strip()))
            last=end
    return {'requestId':data['requestId'],'segments':out}
