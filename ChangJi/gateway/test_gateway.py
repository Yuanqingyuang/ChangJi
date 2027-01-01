import unittest
import tempfile
import os
from server import prepare, filter_result, reserve, envelope
from unittest.mock import patch

class Contract(unittest.TestCase):
    def setUp(self):
        self.data={'requestId':'r','schemaVersion':2,'tasks':[dict(taskId='t',goal='作品')],
                   'frames':[dict(frameId='f',assetId='a',ptsMs=20,windowStartMs=0,assetRev=0,jpeg='/9j/2Q==')]}
    def test_window(self):
        frame=self.data['frames'][0]
        frame.update(ptsMs=37000,windowStartMs=30000)
        self.assertEqual(3,len(prepare(self.data,True)))
        self.data['frames'].append(dict(frame,frameId='g',windowStartMs=31000))
        self.assertRaises(ValueError,prepare,self.data,True)
        self.data['frames'].pop()
        frame['ptsMs']=45000
        self.assertRaises(ValueError,prepare,self.data,True)
    def test_revisions(self):
        data=dict(self.data,projectId='p',inputRev=1,revision=2,planRev=3,modeEpoch=4,consentRev=5,assetId='a',assetRev=6)
        self.assertEqual(6,envelope(data,True)['assetRev'])
        self.assertNotIn('frames',envelope(data))
        self.assertRaises(ValueError,envelope,dict(data,modeEpoch=-1))
    def test_http_round_trip(self):
        import http.client, json, threading, time
        from server import Handler, ThreadingHTTPServer
        tags=dict(requestId="local-demo",schemaVersion=2,projectId="p",inputRev=1,
                  revision=2,planRev=3,modeEpoch=4,consentRev=5)
        body=json.dumps(dict(tags,idea=dict(raw="展台",topic="展览",focus="画面",goal=dict(type="AUTO",ms=0))))
        with tempfile.TemporaryDirectory() as d, patch.dict(os.environ,CJ_SESSION_TOKEN='x'*24,
                CJ_EXPIRES=str(int(time.time()+60)),CJ_USAGE_DB=os.path.join(d,'local.db'),CJ_DAILY_LIMIT="3"), \
                patch("server.infer",return_value={"tasks":[]}) as provider, \
                ThreadingHTTPServer(('127.0.0.1',0),Handler) as server:
            thread=threading.Thread(target=server.serve_forever,daemon=True)
            thread.start()
            def send(token):
                conn=http.client.HTTPConnection(*server.server_address,timeout=3)
                try:
                    conn.request("POST","/v1/plan",body,{"Authorization":"Bearer "+token})
                    response=conn.getresponse()
                    return response.status,json.loads(response.read())
                finally:
                    conn.close()
            try:
                self.assertEqual(401,send("invalid")[0])
                self.assertEqual((200,dict(tags,tasks=[])),send("x"*24))
                self.assertEqual(429,send("x"*24)[0])
                provider.assert_called_once()
            finally:
                server.shutdown()
                thread.join()
    def test_project_limits(self):
        with tempfile.TemporaryDirectory() as d, patch.dict(os.environ,CJ_USAGE_DB=os.path.join(d,'usage.db'),CJ_DAILY_LIMIT='30'):
            for i in range(2):
                self.assertTrue(reserve('r'+str(i),'p','/v1/order',100))
            self.assertFalse(reserve('r2','p','/v1/order',100))
            self.assertFalse(reserve('r3','p','/v1/match',2999900))
            self.assertTrue(reserve('r4','other','/v1/order',100))
    def test_frames(self):
        self.assertEqual(3,len(prepare(self.data,True)))
        self.data['frames']*=2
        self.assertRaises(ValueError,prepare,self.data,True)
    def test_text(self):
        idea=dict(raw='聚会',topic='晚会',focus='告别',goal=dict(type='AUTO',ms=0),uri='private')
        body=prepare(dict(self.data,idea=idea),False)
        self.assertNotIn('private',body)
        self.assertNotIn('jpeg',body)
    def test_evidence(self):
        match=dict(taskId='t',assetId='a',frameIds=['f'],reason='画面中心是作品')
        values=[match,dict(match,assetId='b'),dict(match,frameIds=[]),dict(match,reason='比分')]
        self.assertEqual([match],filter_result(self.data,{'candidates':values},True)['candidates'])
    def test_budget(self):
        with tempfile.TemporaryDirectory() as d, patch.dict(os.environ):
            os.environ['CJ_USAGE_DB']=os.path.join(d,'usage.db')
            os.environ['CJ_DAILY_LIMIT']='2'
            self.assertTrue(reserve('r1'))
            self.assertFalse(reserve('r1'))
            self.assertTrue(reserve('r2'))
            self.assertFalse(reserve('r3'))
    def test_order(self):
        from server import order_result
        data=dict(requestId='r',segments=[dict(id='a',locked=True),dict(id='b',locked=False)])
        self.assertRaises(ValueError,order_result,data,dict(order=['b','a']))
        self.assertRaises(ValueError,order_result,data,dict(order=['a','a']))
        self.assertEqual(['a','b'],order_result(data,dict(order=['a','b']))['order'])
    def test_voice(self):
        import wave,io,base64
        from voice import audio
        buf=io.BytesIO()
        with wave.open(buf,'wb') as wav:
            wav.setparams((1,2,16000,0,'NONE','NONE'))
            wav.writeframes(bytes(32000))
        data=dict(schemaVersion=2,durationMs=1000,wav=base64.b64encode(buf.getvalue()).decode())
        self.assertEqual(32044,len(audio(data)))
        self.assertRaises(ValueError,audio,dict(data,durationMs=999))
        self.assertRaises(ValueError,audio,dict(data,durationMs=60001))
