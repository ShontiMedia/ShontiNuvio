package com.nuvio.tv.shonti.launcher.phonesetup

import android.content.Context
import android.view.View
import com.google.gson.Gson
import com.nuvio.tv.R

/** The phone's page: three steps that tick themselves off as the person flips the switches on the TV. */
internal object HomePhoneSetupPage {
    fun html(context: Context): String {
        val pairs = TvDebugging.pairsWithCode
        fun s(id: Int) = context.getString(id)
        val texts = mapOf(
            "step1" to s(R.string.shonti_phone_setup_step1),
            "step1Hint" to s(R.string.shonti_phone_setup_step1_hint),
            "step2" to s(if (pairs) R.string.shonti_phone_setup_step2_wireless else R.string.shonti_phone_setup_step2_network),
            "step2Hint" to s(if (pairs) R.string.shonti_phone_setup_step2_wireless_hint else R.string.shonti_phone_setup_step2_network_hint),
            "step3Code" to s(R.string.shonti_phone_setup_step3_code),
            "step3CodeHint" to s(R.string.shonti_phone_setup_step3_code_hint),
            "step3Allow" to s(R.string.shonti_phone_setup_step3_allow),
            "step3AllowHint" to s(R.string.shonti_phone_setup_step3_allow_hint),
            "go" to s(R.string.shonti_phone_setup_go),
            "working" to s(R.string.shonti_phone_setup_working),
            "done" to s(R.string.shonti_phone_setup_done),
            "doneHint" to s(R.string.shonti_phone_setup_done_hint),
            "lost" to s(R.string.shonti_phone_setup_lost),
            "e_window" to s(R.string.shonti_phone_setup_error_window),
            "e_code" to s(R.string.shonti_phone_setup_error_code),
            "e_debugging" to s(R.string.shonti_phone_setup_error_debugging),
            "e_allow" to s(R.string.shonti_phone_setup_error_allow),
            "e_refused" to s(R.string.shonti_phone_setup_error_refused),
            "e_restart" to s(R.string.shonti_phone_setup_error_restart),
        )
        val config = context.resources.configuration
        return page(
            language = config.locales[0].language.let { if (it == "iw") "he" else it },
            rtl = config.layoutDirection == View.LAYOUT_DIRECTION_RTL,
            title = s(R.string.shonti_phone_setup_title),
            intro = s(R.string.shonti_phone_setup_intro),
            texts = texts,
        )
    }

    fun page(language: String, rtl: Boolean, title: String, intro: String, texts: Map<String, String>): String {
        fun h(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        // Gson writes < > & as \u escapes, so no text can end the script tag.
        return TEMPLATE.replace("@LANG@", h(language)).replace("@DIR@", if (rtl) "rtl" else "ltr")
            .replace("@TITLE@", h(title)).replace("@INTRO@", h(intro)).replace("@TEXTS@", Gson().toJson(texts))
    }

    private val TEMPLATE = """
<!DOCTYPE html>
<html lang="@LANG@" dir="@DIR@">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>@TITLE@</title>
<style>
*{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent}
body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;background:#000;color:#fff;padding:24px 16px}
main{max-width:560px;margin:0 auto}
h1{font-size:24px;font-weight:700;margin-bottom:8px}
.intro{font-size:15px;color:#aaa;line-height:1.5;margin-bottom:20px}
.step{border:1px solid #2a2a2a;border-radius:16px;padding:16px;margin-bottom:12px;opacity:.5}
.step.now{opacity:1;border-color:#fff}
.step.ok{opacity:.8}
.step h2{font-size:17px;font-weight:600;line-height:1.4}
.step.ok h2::before{content:"✓ ";color:#4caf50}
.body{display:none;font-size:15px;color:#ccc;line-height:1.6;margin-top:8px;white-space:pre-line}
.step.now .body{display:block}
input{display:block;width:100%;margin-top:14px;padding:14px;border-radius:14px;border:1px solid #555;background:#111;color:#fff;
font-size:28px;letter-spacing:8px;text-align:center;direction:ltr}
button{display:block;width:100%;margin-top:14px;padding:15px;border:0;border-radius:100px;background:#fff;color:#000;font-size:17px;font-weight:600}
button:disabled{opacity:.4}
.note{font-size:15px;line-height:1.5;min-height:24px;margin-top:12px;white-space:pre-line}
.note.bad{color:#ff8a80}
#done{display:none;border:1px solid #4caf50;border-radius:16px;padding:20px}
#done h2{font-size:20px;color:#4caf50;margin-bottom:8px}
#done p{font-size:15px;color:#ccc;line-height:1.6;white-space:pre-line}
</style>
</head>
<body><main>
<h1>@TITLE@</h1>
<p class="intro" id="intro">@INTRO@</p>
<div id="steps">
<div class="step" id="s1"><h2></h2><div class="body"></div></div>
<div class="step" id="s2"><h2></h2><div class="body"></div></div>
<div class="step" id="s3"><h2></h2><div class="body"><span></span>
<input id="code" inputmode="numeric" autocomplete="off" maxlength="6" placeholder="000000">
<button id="go"></button></div></div>
</div>
<div id="done"><h2></h2><p></p></div>
<p class="note" id="note" role="status"></p>
</main>
<script>
var T=@TEXTS@;
var $=function(i){return document.getElementById(i)},code=$('code'),go=$('go'),note=$('note'),last=null,sending=false,misses=0;
function step(id,title,hint,cls){var e=$(id);e.className='step '+cls;e.querySelector('h2').textContent=title;
 (e.querySelector('.body span')||e.querySelector('.body')).textContent=hint}
function say(text,bad){note.textContent=text;note.className='note'+(bad?' bad':'')}
function digits(){return code.value.replace(/\D/g,'')}
function enable(){go.disabled=sending||!last||last.state==='working'||(last.needsCode&&digits().length!==6)}
function show(s){last=s;
 var done=s.state==='done',busy=s.state==='working';
 $('steps').style.display=$('intro').style.display=done?'none':'block';$('done').style.display=done?'block':'none';
 step('s1',T.step1,T.step1Hint,s.developer?'ok':'now');
 step('s2',T.step2,T.step2Hint,s.debugging?'ok':(s.developer?'now':''));
 step('s3',s.needsCode?T.step3Code:T.step3Allow,s.needsCode?T.step3CodeHint:T.step3AllowHint,s.debugging?'now':'');
 code.style.display=s.needsCode?'block':'none';
 if(done)say('');else if(busy)say(T.working);else if(s.state==='failed')say(T['e_'+s.problem]||T.e_refused,true);else say('');
 enable()}
function poll(){fetch('status',{cache:'no-store'}).then(function(r){if(!r.ok)throw 0;return r.json()})
 .then(function(s){misses=0;if(!sending)show(s)}).catch(function(){if(++misses>2&&!(last&&last.state==='done'))say(T.lost,true)})
 .then(function(){if(!(last&&last.state==='done'))setTimeout(poll,1500)})}
code.addEventListener('input',function(){code.value=digits();enable()});
go.addEventListener('click',function(){sending=true;enable();say(T.working);
 fetch('run',{method:'POST',body:last.needsCode?digits():''}).then(function(r){if(!r.ok)throw 0;return r.json()})
 .then(function(s){sending=false;code.value='';show(s)}).catch(function(){sending=false;enable();say(T.lost,true)})});
go.textContent=T.go;$('done').querySelector('h2').textContent=T.done;$('done').querySelector('p').textContent=T.doneHint;
poll();
</script>
</body></html>
""".trim()
}
