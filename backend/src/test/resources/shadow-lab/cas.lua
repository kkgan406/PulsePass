-- KEYS[1] is an epoch-specific hash. Ordinary updates never create keys.
-- ARGV: mode (INIT/UPDATE), object, epoch, version, available.
if #KEYS ~= 1 or #ARGV ~= 5 then return 'INVALID_DATA' end
local mode,obj,epoch,version,available=unpack(ARGV)
local function number(s) return s and #s <= 9 and (s == '0' or string.match(s,'^[1-9]%d*$')) end
if (mode ~= 'INIT' and mode ~= 'UPDATE') or not string.match(obj,'^[%w%-]+$') or #obj > 80 or not number(epoch) or epoch == '0' or not number(version) or not number(available) then return 'INVALID_DATA' end
local typ=redis.call('TYPE',KEYS[1]).ok
if typ ~= 'none' and typ ~= 'hash' then return 'INVALID_TYPE' end
if typ == 'none' then
  if mode ~= 'INIT' then return 'MISSING' end
  redis.call('HSET',KEYS[1],'object',obj,'epoch',epoch,'version',version,'available',available,'syncStatus','APPLIED')
  return 'APPLIED'
end
local old=redis.call('HMGET',KEYS[1],'object','epoch','version','available','syncStatus')
if old[1] ~= obj or not number(old[2]) or not number(old[3]) or not number(old[4]) or old[5] ~= 'APPLIED' then return 'INVALID_DATA' end
if old[2] ~= epoch then return 'STALE_EPOCH' end
if tonumber(version) < tonumber(old[3]) then return 'STALE_VERSION' end
if tonumber(version) == tonumber(old[3]) then
  if available == old[4] then return 'ALREADY_APPLIED' else return 'VERSION_CONFLICT' end
end
if mode == 'INIT' then return 'INIT_CONFLICT' end
redis.call('HSET',KEYS[1],'version',version,'available',available,'syncStatus','APPLIED')
return 'APPLIED'
