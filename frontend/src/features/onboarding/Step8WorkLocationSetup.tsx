import { ArrowLeftIcon, ArrowRightIcon, CheckIcon, GlobeIcon } from "lucide-react";
import { Icon } from "@/components/Icon";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import type { RefObject } from "react";
import { type CountryCode } from "@/types/countries";
import { FieldDescription, FieldLabel } from "@/components/ui/field";
import { CountrySelect } from "@/components/CountrySelect";
import { getOfficeCountryDescription } from "@/lib/officeCountry";
import { WizardActions, WizardToggle } from "./WizardParts";
import * as m from "@/paraglide/messages.js";

interface Step8WorkLocationSetupProps {
  isEnabled: boolean;
  onToggle: (enabled: boolean) => void;
  homeCountry: CountryCode | null;
  officeCountry: CountryCode | null;
  onHomeCountryChange: (country: CountryCode | null) => void;
  onOfficeCountryChange: (country: CountryCode | null) => void;
  onPrev: () => void;
  onComplete: () => void;
  isLastStep?: boolean;
  firstButtonRef?: RefObject<HTMLButtonElement | null>;
}

export function Step8WorkLocationSetup({
  isEnabled,
  onToggle,
  homeCountry,
  officeCountry,
  onHomeCountryChange,
  onOfficeCountryChange,
  onPrev,
  onComplete,
  isLastStep,
  firstButtonRef,
}: Step8WorkLocationSetupProps) {
  return (
    <>
      <div className="mb-4 text-center">
        <Icon icon={GlobeIcon} className="text-5xl text-primary" />
        <h4 className="mt-3 text-2xl font-medium">{m.wizard_location_heading()}</h4>
        <p className="text-muted-foreground">{m.wizard_location_subtitle()}</p>
      </div>

      <CountryField
        id="wizard-office-country"
        label={m.office_country_label()}
        description={getOfficeCountryDescription(officeCountry)}
        value={officeCountry}
        onChange={onOfficeCountryChange}
      />

      <WizardToggle
        id="enable-work-location"
        label={m.wizard_location_enable()}
        hint={m.wizard_location_disable_hint()}
        checked={isEnabled}
        onCheckedChange={onToggle}
      />

      {isEnabled && (
        <div className="mt-3 flex flex-col gap-3">
          <Alert variant="info">
            <AlertDescription className="text-current">{m.wizard_location_info()}</AlertDescription>
          </Alert>
          <CountryField
            id="wizard-home-country"
            label={m.home_country_label()}
            description={m.home_country_description()}
            value={homeCountry}
            onChange={onHomeCountryChange}
          />
        </div>
      )}

      <WizardActions
        className="mt-4"
        start={
          <Button variant="outline" size="lg" onClick={onPrev} ref={firstButtonRef}>
            <Icon icon={ArrowLeftIcon} /> {m.back()}
          </Button>
        }
        end={
          <Button size="lg" onClick={onComplete}>
            {isLastStep ? m.wizard_finish_setup() : m.continue()}
            <Icon icon={isLastStep ? CheckIcon : ArrowRightIcon} />
          </Button>
        }
      />
    </>
  );
}

interface CountryFieldProps {
  id: string;
  label: string;
  description: string;
  value: CountryCode | null;
  onChange: (country: CountryCode | null) => void;
}

function CountryField({ id, label, description, value, onChange }: CountryFieldProps) {
  return (
    <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between sm:gap-3">
      <div className="sm:flex-1">
        <FieldLabel htmlFor={id}>{label}</FieldLabel>
        <FieldDescription>{description}</FieldDescription>
      </div>
      <div className="min-w-0 sm:flex-1">
        <CountrySelect inputId={id} value={value} onChange={onChange} ariaLabel={label} />
      </div>
    </div>
  );
}
