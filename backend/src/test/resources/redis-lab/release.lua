-- KEYS: available string, reservation hash. ARGV: requestId, initialStock.
if #KEYS ~= 2 or #ARGV ~= 2 or KEYS[1] == KEYS[2] or not string.match(ARGV[1], '^[%w%-]+$') or #ARGV[1] > 80 then return 'INVALID_STATE' end
local function valid(s)
  return s and (#s <= 10) and (s == '0' or string.match(s, '^[1-9]%d*$')) and tonumber(s) <= 1000000000
end
if not valid(ARGV[2]) then return 'INVALID_STATE' end
local st = redis.call('TYPE', KEYS[1]).ok
local rt = redis.call('TYPE', KEYS[2]).ok
if st ~= 'string' or (rt ~= 'none' and rt ~= 'hash') then return 'INVALID_STATE' end
local stock = redis.call('GET', KEYS[1])
if not valid(stock) or tonumber(stock) > tonumber(ARGV[2]) then return 'INVALID_STATE' end
local state = redis.call('HGET', KEYS[2], ARGV[1])
if state and state ~= 'RESERVED' and state ~= 'RELEASED' then return 'INVALID_STATE' end
if not state then return 'NOT_FOUND' end
if state == 'RELEASED' then return 'ALREADY_RELEASED' end
if tonumber(stock) >= tonumber(ARGV[2]) then return 'INVALID_STATE' end
redis.call('INCR', KEYS[1])
redis.call('HSET', KEYS[2], ARGV[1], 'RELEASED')
return 'RELEASED'
