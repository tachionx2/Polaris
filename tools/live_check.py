"""Si iscrive al topic della condivisione live, decifra il messaggio e lo stampa (verifica end-to-end)."""
import base64, json, sys, time
import paho.mqtt.client as mqtt
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

link = sys.argv[1]
frag = link.split('#', 1)[1]
topic, key = frag.split('.', 1)
def b64u(s): return base64.urlsafe_b64decode(s + '=' * (-len(s) % 4))
k = b64u(key)
got = []
def on_msg(c, u, m):
    raw = b64u(m.payload.decode().strip())
    got.append(json.loads(AESGCM(k).decrypt(raw[:12], raw[12:], None)))
c = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id="chk" + str(int(time.time())))
c.tls_set()
c.on_message = on_msg
c.on_connect = lambda c, u, f, rc, p=None: c.subscribe("polaris/live/" + topic, 1)
c.connect("broker.hivemq.com", 8883, 30)
c.loop_start()
for _ in range(30):
    if got: break
    time.sleep(1)
c.loop_stop()
print("RICEVUTO" if got else "NESSUN MESSAGGIO", json.dumps(got[-1] if got else {}, ensure_ascii=False))
