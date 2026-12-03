-- Lunar's busted output handler: busted's own JSON handler, with every value JSON cannot
-- carry removed from the report first (BUG-527).
--
-- busted 2.3.0's base handler copies each test element one level deep, so nested tables keep
-- their function values: a `pending(...)` entry carries `element.attributes.default_fn`, and
-- dkjson then refuses to encode the whole report. Lunar passes this file as `--output=<path>`.

local REPORT_SECTIONS = { "successes", "pendings", "failures", "errors" }
local ENCODABLE = { table = true, string = true, number = true, boolean = true }

local function encodable(value, visiting)
  if type(value) ~= "table" then
    return value
  end
  if visiting[value] then
    return nil
  end
  visiting[value] = true
  local copy = {}
  for key, item in pairs(value) do
    if ENCODABLE[type(item)] then
      copy[key] = encodable(item, visiting)
    end
  end
  visiting[value] = nil
  return copy
end

return function(options)
  local busted = require("busted")
  local handler = require("busted.outputHandlers.json")(options)

  local function stripUnencodable()
    for _, section in ipairs(REPORT_SECTIONS) do
      handler[section] = encodable(handler[section] or {}, {})
    end
    return nil, true
  end

  busted.subscribe({ "suite", "end" }, stripUnencodable, { priority = 1 })
  return handler
end
