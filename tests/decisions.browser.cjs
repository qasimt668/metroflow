/* End-to-end controller comparison, source editing and portable decision downloads. */
const {chromium}=require('playwright');
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const url=process.env.METROFLOW_STUDIO_URL||'http://127.0.0.1:3000';
(async()=>{
  const browser=await chromium.launch({headless:true,executablePath:process.env.CHROMIUM_PATH||'/usr/bin/chromium'});
  try {
    const page=await browser.newPage({viewport:{width:1512,height:1100}}),errors=[];
    page.on('pageerror',e=>errors.push(e.message));
    await page.goto(url);
    await page.waitForFunction(()=>document.querySelector('#run-status').textContent==='Run complete');
    await page.locator('#example-select').selectOption('adaptive');
    await page.locator('#random-mode').uncheck();
    await page.locator('#control-mode').selectOption('compare');
    async function run(){
      const response=page.waitForResponse(r=>r.url()===url+'/api/run'&&r.request().method()==='POST');
      const navigation=page.waitForEvent('framenavigated',f=>f.parentFrame()===page.mainFrame());
      await page.locator('#run-btn').click();const data=await (await response).json();assert(!data.error,data.error);
      const frame=await navigation;await frame.waitForFunction(()=>!!window.metroflowReplay);
      await page.waitForFunction(()=>!document.querySelector('#run-btn').disabled);return data;
    }
    let data=await run();assert.equal(data.comparison.baseline.completed,80);assert.equal(data.summary.completed,120);
    assert((await page.locator('#decision-summary').textContent()).includes('2 spare dispatches'));
    assert((await page.locator('#comparison-results').textContent()).includes('recommendation: controller'));
    assert.equal(await page.locator('#decision-list .decision-item').count(),data.decisions.length);
    await page.locator('.decision-card summary').click();assert(await page.locator('#decision-list .decision-item').first().isVisible());
    await page.locator('.decision-card summary').click();
    const download=page.waitForEvent('download');await page.locator('#export-decisions').click();
    assert.deepEqual(JSON.parse(fs.readFileSync(await (await download).path(),'utf8')),data.comparison);
    await page.locator('#use-recommended').click();assert.equal(await page.locator('#control-mode').inputValue(),'source');
    assert((await page.locator('#source').inputValue()).includes('controller "operations"'));
    data=await run();assert.equal(data.summary.completed,120);
    await page.locator('#control-mode').selectOption('off');data=await run();assert.equal(data.summary.completed,80);
    assert.equal(await page.locator('#use-recommended').isDisabled(),true);
    assert((await page.locator('#source').inputValue()).includes('controller "operations"'));
    await page.locator('#control-mode').selectOption('compare');data=await run();
    await page.locator('#source').focus();await page.keyboard.press('Control+End');
    await page.locator('.brand').click();
    await page.screenshot({path:path.join(__dirname,'../build/decision-support-desktop.png'),fullPage:true});
    await page.setViewportSize({width:390,height:844});
    assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
    await page.locator('#preview').scrollIntoViewIfNeeded();await page.waitForTimeout(150);
    await page.screenshot({path:path.join(__dirname,'../build/decision-support-mobile.png'),fullPage:true});
    assert.deepEqual(errors,[]);
    console.log('PASS: controller comparison, source preservation, recommendation editing, decision JSON download and desktop/mobile layouts');
  } finally { await browser.close(); }
})().catch(e=>{console.error(e);process.exit(1);});
