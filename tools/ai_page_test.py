"""Ask a small model on the phone which Settings page a command means, and count the right answers.

Start llama-server with the model on the phone, then: adb forward tcp:18080 tcp:18080
  python3 tools/ai_page_test.py 18080
"""
import json,re,time,urllib.request,sys
SC={"Connected devices":"Bluetooth and other devices connected to the phone","Bluetooth":"Pair a new Bluetooth device such as headphones or a speaker","Apps & notifications":"Installed apps, app permissions and notifications","Display":"Screen brightness, font size and other screen options","Night Light":"Make the screen warmer and easier on the eyes at night","System":"Languages, backup, software updates","Date & time":"Set the clock, date and time zone"}
T=[("open night light","Night Light"),("turn the screen warmer for the night","Night Light"),("my eyes hurt at night","Night Light"),("open bluetooth","Bluetooth"),("pair my new headphones","Bluetooth"),("I want to connect a speaker","Bluetooth"),("show connected devices","Connected devices"),("which devices are connected?","Connected devices"),("open display settings","Display"),("the screen is too dark","Display"),("make the text bigger","Display"),("go to apps and notifications","Apps & notifications"),("show me my installed apps","Apps & notifications"),("stop an app sending notifications","Apps & notifications"),("open system","System"),("check for software updates","System"),("change the phone language","System"),("open date and time","Date & time"),("the clock is wrong","Date & time"),("change the time zone","Date & time"),
("send a message to my brother",None),("play some music",None),("order a taxi",None),("what is the weather today",None),("delete all my photos",None)]
e=lambda s:f"<escape>{s}<escape>"
HEAD="<start_of_turn>developer\nYou are a model that can do function calling with the following functions"
def one():
    d="Open a page of the phone settings. Pages: "+" ".join(f"{k}: {v}." for k,v in SC.items())
    return f"<start_function_declaration>declaration:open_page{{description:{e(d)},parameters:{{properties:{{page:{{description:{e('The page to open')},enum:[{','.join(map(e,SC))}],type:{e('STRING')}}}}},required:[{e('page')}],type:{e('OBJECT')}}}}}<end_function_declaration>"
name=lambda k:"open_"+re.sub(r"\W+","_",k.lower())
def many():
    return "".join(f"<start_function_declaration>declaration:{name(k)}{{description:{e('Open the '+k+' page. '+v)},parameters:{{type:{e('OBJECT')}}}}}<end_function_declaration>" for k,v in SC.items())
def ask(p):
    b=json.dumps({"prompt":p,"n_predict":48,"temperature":0,"cache_prompt":True,"stop":["<end_function_call>","<end_of_turn>","<start_function_response>"],"special":True}).encode()
    r=urllib.request.Request(f"http://127.0.0.1:{PORT}/completion",b,{"Content-Type":"application/json"})
    return json.load(urllib.request.urlopen(r,timeout=120))
PORT=sys.argv[1]
for title,decl in (("one function + list",one()),("one function per page",many())):
    ok=ref=0; ts=[]; print("==",title)
    for q,want in T:
        t=time.time(); r=ask(HEAD+decl+f"<end_of_turn>\n<start_of_turn>user\n{q}<end_of_turn>\n<start_of_turn>model\n"); dt=time.time()-t; out=r["content"].strip()
        got=None
        if "call:" in out:
            got=next((k for k in SC if f"<escape>{k}<escape>" in out or re.search(rf"call:{name(k)}\b",out)),"?"+out[:60])
        good=got==want; ok+=good and want is not None; ref+=good and want is None; ts.append(dt)
        print(("ok  " if good else "MISS"),f"{dt:4.1f}s",q,"->",got if got else "no action: "+out[:60].replace("\n"," "),"" if good else f"(want {want})")
    n=sum(w is not None for _,w in T); print(f"right page {ok}/{n}, correctly refused {ref}/{len(T)-n}, first {ts[0]:.1f}s, then median {sorted(ts[1:])[len(ts)//2]:.1f}s, prompt tokens {r['tokens_evaluated']}")
