/* Interactive Studio regression checks. Start ./metroflow gui first. */
const {chromium}=require('playwright');
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const url=process.env.METROFLOW_STUDIO_URL||'http://127.0.0.1:3000';
(async()=>{
  const browser=await chromium.launch({headless:true,executablePath:process.env.CHROMIUM_PATH||(fs.existsSync('/usr/bin/chromium')?'/usr/bin/chromium':undefined)});
  try{
    const page=await browser.newPage({viewport:{width:1512,height:1000}}),errors=[],external=[];
    page.on('pageerror',e=>errors.push(e.message));
    page.on('request',r=>{if(/^https?:/.test(r.url())&&!r.url().startsWith(url))external.push(r.url());});
    await page.goto(url);await page.waitForFunction(()=>document.querySelector('#run-status').textContent==='Run complete');
    assert.equal(await page.title(),'MetroFlow Studio · Edit & simulate');
    const original=await page.locator('#source').inputValue();assert(original.includes('BlueReturn'));
    async function run(status=200){
      const responsePromise=page.waitForResponse(r=>r.url()===url+'/api/run'&&r.request().method()==='POST');
      const nav=status===200?page.waitForEvent('framenavigated',f=>f.parentFrame()===page.mainFrame()):null;
      await page.locator('#run-btn').click();const response=await responsePromise;assert.equal(response.status(),status);const data=await response.json();
      if(nav){const frame=await nav;await frame.waitForFunction(()=>!!window.metroflowReplay);}
      await page.waitForFunction(()=>!document.querySelector('#run-btn').disabled);
      return data;
    }
    await page.locator('#fresh-seed').uncheck();await page.locator('#seed').fill('42');
    const a=await run();assert.equal(a.seed,42);assert.equal(a.plan.length,5);
    await page.locator('#plan-tab').click();assert.equal(await page.locator('#plan-rows tr').count(),5);
    const counts=await page.locator('#plan-rows .count').allTextContents();assert.deepEqual(counts,a.plan.map(r=>String(r.passengers)));
    const b=await run();assert.deepEqual(a.plan,b.plan);assert.deepEqual(a.summary,b.summary);
    await page.locator('#seed').fill('43');const c=await run();assert.notDeepEqual(a.plan,c.plan);
    await page.locator('#new-seed').click();assert.notEqual(await page.locator('#seed').inputValue(),'43');
    assert(!(await page.locator('#fresh-seed').isChecked()));
    await page.locator('#priority-btn').click();assert(await page.locator('#priority-dialog').isVisible());
    assert((await page.locator('#priority-dialog').textContent()).includes('FIFO'));await page.keyboard.press('Escape');
    await page.locator('#generated-tab').click();assert((await page.locator('#generated-source').textContent()).includes('generated_riders_'));
    // Last successful run, not the pending seed, is used by Use as editable code.
    page.once('dialog',d=>d.accept());await page.locator('#use-generated').click();
    assert(!(await page.locator('#random-mode').isChecked()));
    assert((await page.locator('#source').inputValue()).includes('generated_riders_'));
    const fixed=await run();assert.deepEqual(fixed.summary,c.summary);assert.equal(fixed.randomized,false);
    const generated=await page.locator('#source').inputValue();
    await page.locator('#source').fill(generated.replace('Central City / Morning interchange','My edited network'));
    assert.equal(await page.locator('#run-status').textContent(),'Changes not run');
    const edited=await run();assert.equal(edited.name,'My edited network');
    const previewBefore=await page.locator('#preview-title').textContent();
    await page.locator('#source').fill('network "bad" {\nstation A\nroute R: A -> Missing travel 1 minutes\n}\nrun scenario "bad" from 07:00 to 08:00');
    const error=await run(422);assert(error.line>0);assert(await page.locator('#error-box').isVisible());
    assert.equal(await page.locator('#preview-title').textContent(),previewBefore);
    assert((await page.locator('#toast').textContent()).includes('last successful run'));
    await page.locator('#source').fill(original);await page.locator('#random-mode').check();await page.locator('#seed').fill('42');const restored=await run();
    const frame=page.frames().find(f=>f.parentFrame()===page.mainFrame());
    assert.equal(await frame.locator('#completed').textContent(),'0');
    await frame.locator('#play').click();await page.waitForTimeout(300);await frame.locator('#play').click();
    assert(await frame.evaluate(()=>window.metroflowReplay.time>window.metroflowReplay.run.start));
    await frame.locator('#scrub').fill('25440');
    assert.equal(await frame.locator('#clock').textContent(),'07:04:00');
    const replayDownload=page.waitForEvent('download');await page.locator('#export-html').click();const replay=await replayDownload;
    assert.equal(fs.readFileSync(await replay.path(),'utf8'),restored.html);
    const codeDownload=page.waitForEvent('download');await page.locator('#save-code').click();const code=await codeDownload;
    assert.equal(fs.readFileSync(await code.path(),'utf8'),original);
    // Draft recovery preserves edits and uses the real server after reloading.
    await page.locator('#source').fill(original.replace('Central City / Morning interchange','Saved browser draft'));await page.waitForTimeout(300);
    await page.reload();await page.waitForFunction(()=>document.querySelector('#run-status').textContent==='Run complete');
    assert((await page.locator('#source').inputValue()).includes('Saved browser draft'));
    assert.equal(await page.locator('#preview-title').textContent(),'Saved browser draft');
    await page.locator('#source').fill(original);await page.locator('#seed').fill('42');await run();
    let current=page.frames().find(f=>f.parentFrame()===page.mainFrame());await current.locator('#scrub').fill('25440');
    await page.locator('#source').focus();await page.keyboard.press('Control+Home');await page.keyboard.press('Tab');
    assert((await page.locator('#source').inputValue()).startsWith('  #'));
    // Revert the indentation so the final screen has a clean successful run.
    await page.locator('#source').fill(original);await run();current=page.frames().find(f=>f.parentFrame()===page.mainFrame());await current.locator('#scrub').fill('25440');
    await page.locator('.brand').click();await page.screenshot({path:path.join(__dirname,'../build/studio-desktop.png'),fullPage:true});
    await page.setViewportSize({width:390,height:844});assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'no page-level horizontal overflow on mobile');
    await page.locator('#plan-tab').click();assert(await page.locator('#plan-panel').isVisible());await page.locator('#code-tab').click();
    await page.locator('#preview').scrollIntoViewIfNeeded();
    const mobileFrame=page.frames().find(f=>f.parentFrame()===page.mainFrame());
    await mobileFrame.locator('#restart').click();await mobileFrame.locator('#play').click();await page.waitForTimeout(250);await mobileFrame.locator('#play').click();
    assert(await mobileFrame.evaluate(()=>window.metroflowReplay.time>window.metroflowReplay.run.start));
    await mobileFrame.locator('#scrub').fill('25440');
    await page.waitForTimeout(150);
    await page.screenshot({path:path.join(__dirname,'../build/studio-mobile.png'),fullPage:true});
    assert.deepEqual(errors,[]);assert.deepEqual(external,[]);
    console.log('PASS: editable code, run/recover, inline errors, seeded/repeated/random demand, all-station plan, generated-code editing, playback, downloads, priority help, draft recovery, mobile layout and no external requests/page errors');
  }finally{await browser.close();}
})().catch(e=>{console.error(e);process.exit(1);});
