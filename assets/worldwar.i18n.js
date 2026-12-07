/* 世界大战 · i18n（第三轮：新增界面 + HUD/设置/军备/国策/空海全量中英） */
(function () {
  'use strict';
  var D = {
    zh: {
      'tab.nat': '国情', 'tab.inner': '内政', 'tab.army': '军备', 'tab.tech': '科技',
      'tab.report': '战报', 'tab.codex': '图鉴', 'tab.set': '设置', 'tab.focus': '国策', 'tab.sea': '空海',
      'focus.title': '国策树', 'focus.cur': '进行中', 'focus.none': '未选择国策',
      'focus.prog': '进度', 'focus.done': '已完成', 'focus.pick': '选择',
      'focus.req': '前置', 'focus.cost': '耗时',
      'sea.title': '空海力量', 'sea.air': '空军', 'sea.navy': '海军',
      'sea.fighter': '战斗机', 'sea.cas': '近距支援机', 'sea.dd': '驱逐舰', 'sea.bb': '主力舰',
      'sea.build': '建造', 'sea.airSup': '制空权', 'sea.navySup': '航运力', 'sea.noPort': '无港口',
      'army.tpl': '师编制', 'army.eq': '装备充盈', 'army.switch': '换装',
      'army.lowEq': '缺装，战力打折',
      'set.fog': '战争迷雾', 'set.lang': '语言', 'set.on': '开', 'set.off': '关',
      'fog.hidden': '情报不足：该地区尚未侦察',
      'ui.pp': 'PP', 'ui.tension': '紧张度', 'ui.day': '天', 'ui.gold': '金',
      'evt.title': '历史事件', 'evt.ok': '确定'
    },
    en: {
      'tab.nat': 'State', 'tab.inner': 'Home', 'tab.army': 'Army', 'tab.tech': 'Tech',
      'tab.report': 'Reports', 'tab.codex': 'Codex', 'tab.set': 'Settings', 'tab.focus': 'Focus', 'tab.sea': 'Air/Sea',
      'focus.title': 'Focus Tree', 'focus.cur': 'In Progress', 'focus.none': 'No focus selected',
      'focus.prog': 'Progress', 'focus.done': 'Completed', 'focus.pick': 'Pick',
      'focus.req': 'Requires', 'focus.cost': 'Days',
      'sea.title': 'Air & Naval', 'sea.air': 'Air Force', 'sea.navy': 'Navy',
      'sea.fighter': 'Fighters', 'sea.cas': 'Close Air Support', 'sea.dd': 'Destroyers', 'sea.bb': 'Capital Ships',
      'sea.build': 'Build', 'sea.airSup': 'Air Superiority', 'sea.navySup': 'Sea Lift', 'sea.noPort': 'No port',
      'army.tpl': 'Division Template', 'army.eq': 'Equipment', 'army.switch': 'Convert',
      'army.lowEq': 'Short on equipment, combat power reduced',
      'set.fog': 'Fog of War', 'set.lang': 'Language', 'set.on': 'On', 'set.off': 'Off',
      'fog.hidden': 'No intel: this area has not been reconnoitered',
      'ui.pp': 'PP', 'ui.tension': 'Tension', 'ui.day': 'days', 'ui.gold': 'gold',
      'evt.title': 'Historical Event', 'evt.ok': 'OK'
    }
  };
  var lang = 'zh';
  try { lang = localStorage.getItem('ww_lang') || 'zh'; } catch (e) { }
  window.WWI18N = D;
  window.T = function (k, dv) {
    var t = D[lang] || D.zh;
    if (t[k] !== undefined) return t[k];
    if (D.zh[k] !== undefined) return D.zh[k];
    return dv === undefined ? k : dv;
  };
  window.setLang = function (l) {
    lang = (l === 'en') ? 'en' : 'zh';
    try { localStorage.setItem('ww_lang', lang); } catch (e) { }
    return lang;
  };
  window.getLang = function () { return lang; };
})();
